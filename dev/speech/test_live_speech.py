import threading
import time
import unittest
from live_speech import LiveText


class LiveTextTests(unittest.TestCase):
    def test_append_and_final_are_prefix_preserving_and_idempotent(self):
        text = LiveText('第一句。', threading.Event())
        text.update('第一句。第二句。')
        text.update('第一句。第二句。', True)
        text.update('第一句。第二句。', True)
        self.assertEqual(text.snapshot(), ('第一句。第二句。', True))
        with self.assertRaises(ValueError):text.update('第一句。更改第二句。')
        with self.assertRaises(ValueError):text.update('第一句。第二句。第三句。')

    def test_wait_is_released_by_text_and_by_cancel(self):
        cancel = threading.Event()
        text = LiveText('第一句。', cancel)
        result = []
        thread = threading.Thread(target=lambda:result.append(text.snapshot(('第一句。',False))))
        thread.start();text.update('第一句。第二句。');thread.join(1)
        self.assertFalse(thread.is_alive());self.assertEqual(result[0][0],'第一句。第二句。')
        cancel.set()
        with self.assertRaises(InterruptedError):text.snapshot()


if __name__ == '__main__':unittest.main()
