import base64
import io
import unittest
import wave
import qwen_worker as worker


def audio(seconds=1, channels=1, rate=16000):
    buffer = io.BytesIO()
    with wave.open(buffer, "wb") as file:
        file.setnchannels(channels)
        file.setsampwidth(2)
        file.setframerate(rate)
        file.writeframes(b"\0\0" * seconds * channels * rate)
    return base64.b64encode(buffer.getvalue()).decode("ascii")


class ProtocolTests(unittest.TestCase):
    def test_silence_does_not_load_a_model(self):
        result = worker.dispatch(dict(operation="recognize", audio=audio()))
        self.assertTrue(result["silent"])
        self.assertEqual({}, worker.models)

    def test_validates_audio_before_model_loading(self):
        for value in [audio(46), audio(channels=2), audio(rate=48000), base64.b64encode(b"not wav").decode("ascii")]:
            with self.assertRaises(ValueError): worker.dispatch(dict(operation="recognize", audio=value))
        self.assertEqual({}, worker.models)

    def test_rejects_business_commands(self):
        with self.assertRaises(ValueError): worker.dispatch(dict(operation="register"))


if __name__ == "__main__": unittest.main()
