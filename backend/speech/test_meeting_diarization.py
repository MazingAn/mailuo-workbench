import collections
import unittest
from unittest.mock import patch

import numpy as np

from meeting_diarization import MeetingDiarization, assign


class MeetingDiarizationTests(unittest.TestCase):
    def setUp(self):
        self.engine = MeetingDiarization.__new__(MeetingDiarization)
        self.engine.meetings = collections.OrderedDict()
        self.audio = np.ones(16000, dtype='float32')
        def turns(audio, groups):
            return [[0, len(audio), assign(np.array([1., 0.]), groups, set())]]
        self.engine.turns = turns

    def run_chunk(self, scope='A', chunk='1', audio=None, recognize=lambda _: '会议发言'):
        return self.engine.transcribe(scope, chunk, self.audio if audio is None else audio,
                                      recognize, lambda: None)

    def test_atomic_retry_and_scope(self):
        def interrupted(_):
            raise InterruptedError
        with self.assertRaises(InterruptedError):
            self.run_chunk(recognize=interrupted)
        self.assertFalse(self.engine.meetings)
        result = self.run_chunk()
        self.assertEqual(result, self.run_chunk(recognize=interrupted))
        self.assertTrue(self.run_chunk(audio=self.audio * .5)['chunkConflict'])
        original = result['segments'][0]['speakerGroupId']
        self.assertEqual(original, self.run_chunk(chunk='2')['segments'][0]['speakerGroupId'])
        self.assertNotEqual(original, self.run_chunk(scope='B')['segments'][0]['speakerGroupId'])

    def test_idle_scope_gets_fresh_group(self):
        with patch('meeting_diarization.time.monotonic', return_value=10):
            first = self.run_chunk()
        with patch('meeting_diarization.time.monotonic', return_value=7300):
            restarted = self.run_chunk()
        self.assertNotEqual(first['segments'][0]['speakerGroupId'], restarted['segments'][0]['speakerGroupId'])

    def test_ambiguous_and_short_evidence(self):
        groups = {}
        feature = np.array([1., 0.])
        self.assertIsNone(assign(feature, groups, set(), short=True))
        key = assign(feature, groups, set())
        self.assertEqual(key, assign(feature, groups, set(), short=True))
        self.assertIsNone(assign(feature, groups, {key}))
        groups['similar'] = np.array([.99, .141])
        self.assertIsNone(assign(feature, groups, set()))


if __name__ == '__main__':
    unittest.main()
