import unittest
import numpy as np
from speech_pcm import SpeechPauses


class SpeechPausesTests(unittest.TestCase):
    def test_preserves_speech_and_short_breath(self):
        voice = np.sin(np.arange(24000, dtype=np.float32) * 0.1) * 0.2
        source = np.concatenate((voice, np.zeros(2400, dtype=np.float32), voice))
        np.testing.assert_array_equal(SpeechPauses(24000).feed(source, final=True), source)

    def test_long_silence_shrinks_without_cutting_either_side(self):
        before = np.full(4800, 0.2, dtype=np.float32)
        after = np.full(6000, -0.1, dtype=np.float32)
        source = np.concatenate((before, np.zeros(19200, dtype=np.float32), after))
        pauses = SpeechPauses(24000)
        result = pauses.feed(source, final=True)
        np.testing.assert_array_equal(result[:4800], before)
        np.testing.assert_array_equal(result[-6000:], after)
        self.assertEqual(len(result), len(before) + 5280 + len(after))
        self.assertEqual(pauses.removed, 13920)

    def test_network_frame_boundaries_do_not_change_result_or_tail(self):
        rng = np.random.default_rng(20261126)
        source = np.concatenate((rng.uniform(-0.2, 0.2, 3333).astype('float32'), np.zeros(28013, dtype='float32'), rng.uniform(-0.2, 0.2, 7117).astype('float32')))
        whole = SpeechPauses(24000).feed(source, final=True)
        stream = SpeechPauses(24000)
        chunks = [stream.feed(source[n:n+997]) for n in range(0, len(source), 997)]
        chunks.append(stream.feed([], final=True))
        np.testing.assert_array_equal(np.concatenate(chunks), whole)
        self.assertTrue(np.array_equal(whole[-117:], source[-117:]))


if __name__ == '__main__':
    unittest.main()
