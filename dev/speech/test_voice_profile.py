import unittest
from voice_profile import resolve_voice, STYLE, VOICES


class VoiceProfileTests(unittest.TestCase):
    def test_every_entry_and_operation_uses_the_same_configured_snapshot(self):
        policy = dict(id='qwen3-uncle_fu-workplace-v7', speaker='uncle_fu', version=7, instruction=STYLE)
        for entry in ['ordinary', 'contract', 'project']:
            for operation in ['synthesize', 'synthesize-stream', 'synthesize-live']:
                result = resolve_voice(dict(operation=operation, context=entry, voice=policy))
                self.assertEqual(result['id'], policy['id'])
                self.assertEqual(result['speaker'], 'uncle_fu')
                self.assertEqual(result['instruction'], STYLE)
        self.assertEqual(resolve_voice({})['speaker'], 'vivian')
        preview=dict(id='qwen3-serena-preview-v1',speaker='serena',version=1,instruction=STYLE)
        self.assertEqual(resolve_voice(dict(voice=preview))['id'],preview['id'])
        preview['version']=2
        with self.assertRaises(ValueError):resolve_voice(dict(voice=preview))

    def test_bad_or_mismatched_policy_never_silently_falls_back(self):
        for policy in [dict(speaker='other', version=1), dict(speaker='vivian', version=True),
                       dict(speaker='vivian', version=2, id='qwen3-serena-workplace-v2', instruction=STYLE),
                       dict(speaker='vivian', version=1, id='qwen3-vivian-workplace-v1', instruction='随意变声')]:
            with self.assertRaises(ValueError): resolve_voice(dict(voice=policy))
        self.assertEqual(len(VOICES), 5)


if __name__ == '__main__': unittest.main()
