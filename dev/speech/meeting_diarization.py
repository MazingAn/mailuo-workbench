"""Meeting-local anonymous speaker groups. No audio or embeddings are written to disk."""
import collections
import hashlib
import time
import uuid

import numpy as np

RATE = 16000
WINDOW = 10 * RATE
SHIFT = 270
RECEPTIVE = 991
MAX_GROUPS = 100


def normal(vector):
    value = vector / max(1e-8, np.linalg.norm(vector))
    return value if np.isfinite(value).all() and np.linalg.norm(value) > .99 else None


def assign(embedding, groups, blocked, short=False):
    if embedding is None:
        return None
    scores = sorted(((float(embedding @ centroid), key) for key, centroid in groups.items()), reverse=True)
    if scores:
        score, key = scores[0]
        threshold, margin = (.68, .18) if short else (.55, .10)
        if score >= threshold and key not in blocked and (len(scores) == 1 or score - scores[1][0] >= margin):
            if not short:
                groups[key] = normal(.85 * groups[key] + .15 * embedding)
            return key
        if score >= .37:
            return None
    if short or len(groups) == MAX_GROUPS:
        return None
    key = str(uuid.uuid4())
    groups[key] = embedding
    return key


class MeetingDiarization:
    def __init__(self, root):
        import onnxruntime as ort
        opts = ort.SessionOptions()
        opts.intra_op_num_threads = 2
        opts.inter_op_num_threads = 1
        def session(filename):
            return ort.InferenceSession(str(root / filename), opts, providers=['CPUExecutionProvider'])
        self.segmentation = session('pyannote-segmentation-3.0-fp32.onnx')
        self.speaker = session('3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx')
        self.meetings = collections.OrderedDict()

    def embedding(self, samples):
        import torch
        from torchaudio.compliance.kaldi import fbank
        if len(samples) < .55 * RATE:
            return None
        features = fbank(torch.from_numpy(samples).unsqueeze(0), sample_frequency=RATE,
                         num_mel_bins=80, dither=0, window_type='povey', use_energy=False)
        features -= features.mean(dim=0)
        vector = self.speaker.run(None, {'x': features.numpy()[None]})[0][0]
        return normal(vector)

    def regions(self, samples):
        # This ONNX export accepts dynamic time. Long artificial silence changes
        # waveform normalization and produced phantom overlap on short real turns.
        padded = np.pad(samples, (0, max(0, RECEPTIVE * 3 - len(samples))))
        raw = self.segmentation.run(None, {'x': padded[None, None]})[0][0]
        # Each output frame is centered on its receptive field. Classes 4..6
        # encode overlapped speech and cannot yield a single speaker identity.
        count = min(len(raw), max(1, round((len(samples) - RECEPTIVE / 2) / SHIFT) + 1))
        logits = raw[:count] - raw[:count].max(axis=1, keepdims=True)
        probs = np.exp(logits)
        probs /= probs.sum(axis=1, keepdims=True)
        # Smooth posteriors over five frames without dropping short interjections.
        padded_probs = np.pad(probs, ((2, 2), (0, 0)), mode='edge')
        probs = sum(padded_probs[i:i + count] for i in range(5)) / 5
        classes = probs.argmax(axis=1)
        labels = np.minimum(classes, 4)
        boundaries = [0, *np.flatnonzero(np.diff(labels)) + 1, len(labels)]
        regions = []
        def edge(i):
            if i == 0:
                return 0
            if i == count:
                return len(samples)
            return min(len(samples), round((i - .5) * SHIFT + RECEPTIVE / 2))
        for first, last in zip(boundaries, boundaries[1:]):
            label = int(labels[first])
            if label == 0:
                continue
            start, end = edge(first), edge(last)
            if end - start < .08 * RATE:
                continue
            confidence = probs[first:last, label].mean() if label < 4 else 0
            local = label if confidence >= .62 else None
            if regions and regions[-1][2] == local and start - regions[-1][1] <= .30 * RATE:
                regions[-1][1] = end
            else:
                regions.append([start, end, local])
        return regions

    def turns(self, audio, groups):
        turns = []
        # Analyze overlapping model windows. Keep the central region once;
        # local output channels are permutation-invariant across windows.
        core = WINDOW - RATE
        # A browser worklet can exceed the 10-second boundary by one audio packet.
        single_window = len(audio) <= WINDOW + RATE // 10
        for offset in range(0, len(audio), len(audio) if single_window else core):
            left = max(0, offset - RATE // 2)
            right = len(audio) if single_window else min(len(audio), left + WINDOW)
            core_end = len(audio) if single_window else min(len(audio), offset + core)
            samples = audio[left:right]
            regions = self.regions(samples)
            speakers = {}
            labels = {label for _, _, label in regions if label is not None}
            # Estimate a local channel with clean speech from the whole window.
            for label in sorted(labels, key=lambda v: -sum(b-a for a,b,l in regions if l == v)):
                clean = np.concatenate([samples[a:b] for a,b,l in regions if l == label])
                speakers[label] = assign(self.embedding(clean), groups, set(speakers.values()),
                                         short=len(clean) < .85 * RATE)
            for start, end, label in regions:
                a, b = max(offset, start + left), min(core_end, end + left)
                if a >= b:
                    continue
                group = speakers.get(label)
                if turns and group is not None and turns[-1][2] == group and a - turns[-1][1] <= .30 * RATE:
                    turns[-1][1] = b
                else:
                    turns.append([a, b, group])
        return turns

    def transcribe(self, scope, chunk_id, audio, recognize, check_cancel):
        # The JSONL worker executes one job at a time. Publish centroids and
        # results together only after all ASR calls succeed.
        now = time.monotonic()
        while self.meetings and next(iter(self.meetings.values()))[0] < now - 7200:
            self.meetings.popitem(last=False)
        _, prior_groups, chunks = self.meetings.get(scope, (now, {}, {}))
        fingerprint = hashlib.sha256(audio.tobytes()).digest()
        if chunk_id in chunks:
            prior_hash, result = chunks[chunk_id]
            if prior_hash != fingerprint:
                return dict(chunkConflict=True)
            self.meetings[scope] = (now, prior_groups, chunks)
            self.meetings.move_to_end(scope)
            return result
        if len(chunks) >= 4096:
            return dict(chunkLimit=True)
        groups = prior_groups.copy()
        segments = []
        for start, end, group in self.turns(audio, groups):
            check_cancel()
            text = recognize(audio[start:end]).strip()
            if text:
                segments.append(dict(startMs=round(start / 16), endMs=round(end / 16),
                                     text=text, speakerGroupId=group))
        check_cancel()
        result = dict(segments=segments, audioMs=round(len(audio) / 16), silent=not segments,
                      model='Qwen3-ASR-0.6B', diarizationModel='pyannote-3.0+3D-Speaker-CAM++')
        chunks[chunk_id] = (fingerprint, result)
        self.meetings[scope] = (time.monotonic(), groups, chunks)
        self.meetings.move_to_end(scope)
        if len(self.meetings) > 16:
            self.meetings.popitem(last=False)
        return result
