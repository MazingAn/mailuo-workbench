"""对话朗读的在线停顿收口；只缩短持续静音，不改人声波形、音高或采样率。"""
import numpy as np


class SpeechPauses:
    def __init__(self, rate, maximum_ms=220, threshold=0.001):
        self.block = max(1, rate // 100)  # 10 ms能量窗，跨网络帧保留未满窗口。
        self.maximum = round(rate * maximum_ms / 1000)
        self.threshold = threshold
        self.tail = np.empty(0, dtype=np.float32)
        self.quiet = 0
        self.removed = 0

    def feed(self, audio, final=False):
        values = np.concatenate((self.tail, np.asarray(audio, dtype=np.float32).reshape(-1)))
        end = len(values) if final else len(values) // self.block * self.block
        self.tail = values[end:].copy()
        kept = []
        for at in range(0, end, self.block):
            block = values[at:min(at + self.block, end)]
            if np.sqrt(np.mean(block * block)) < self.threshold:
                count = max(0, min(len(block), self.maximum - self.quiet))
                self.quiet += len(block)
                self.removed += len(block) - count
                if count:
                    kept.append(block[:count])
            else:
                self.quiet = 0
                kept.append(block)
        return np.concatenate(kept) if kept else np.empty(0, dtype=np.float32)
