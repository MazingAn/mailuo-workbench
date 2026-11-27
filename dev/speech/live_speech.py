"""千问双向流：同一次声学生成接收追加正文，跨句保留KV与声码器上下文。

CUDA采样循环基于 faster-qwen3-tts 0.3.2（MIT，见同目录NOTICE），
增加有界文本等待、前缀确认、取消及正文结束后才允许EOS。
"""
import threading
import time


class LiveText:
    def __init__(self, text, cancel):
        self.condition = threading.Condition()
        self.text = text
        self.complete = False
        self.cancel = cancel
        self.updated = time.monotonic()

    def update(self, text, complete=False):
        with self.condition:
            if not text.startswith(self.text) or len(text) > 5000 or (self.complete and text != self.text):
                raise ValueError('连续朗读正文前缀发生变化')
            self.text = text
            self.complete = self.complete or complete
            self.updated = time.monotonic()
            self.condition.notify_all()

    def snapshot(self, previous=None):
        with self.condition:
            while previous == (self.text, self.complete):
                if self.cancel.is_set():
                    raise InterruptedError('连续朗读已取消')
                if time.monotonic() - self.updated > 120:
                    raise TimeoutError('等待后续正文超时')
                self.condition.wait(0.1)
            if self.cancel.is_set():
                raise InterruptedError('连续朗读已取消')
            return self.text, self.complete


def generate(model, live, voice, chunk_size=8):
    import numpy as np
    import torch
    from faster_qwen3_tts.sampling import apply_repetition_penalty, sample_logits

    def as_array(value):
        return value.flatten().cpu().numpy() if hasattr(value, 'cpu') else np.asarray(value).reshape(-1)

    with torch.inference_mode():
        text, _ = live.snapshot()
        m, talker, config, tie, mask, initial, pad = model._prepare_generation_custom(
            text=text, language='Chinese', speaker=voice['speaker'], instruct=voice['instruction'], non_streaming_mode=False)
        state = None
        ids = None
        hidden = None
        consumed = 1  # 第一个正文token已经在prefill里；之后只追加未消费的token。
        final = False
        eos_sent = False
        eos = m.talker.text_projection(m.talker.get_text_embeddings()(
            torch.tensor([[m.config.tts_eos_token_id]], device=tie.device, dtype=torch.long)))

        def next_text(index):
            nonlocal state, ids, hidden, consumed, final, eos_sent
            while True:
                current = live.snapshot()
                if current != state:
                    text, final = current
                    token_ids = model.model._tokenize_texts([model.model._build_assistant_text(text)])[0][:, 3:-5]
                    if ids is not None and not torch.equal(ids[:, :consumed], token_ids[:, :consumed]):
                        raise ValueError('连续朗读已消费文本的分词前缀变化')
                    ids = token_ids
                    hidden = m.talker.text_projection(m.talker.get_text_embeddings()(ids))
                    state = current
                if index + 1 < hidden.shape[1]:
                    consumed = max(consumed, index + 2)
                    return hidden[:, index+1:index+2]
                if final:
                    if not eos_sent:
                        eos_sent = True
                        return eos
                    return pad
                live.snapshot(state)  # 有界等待；读线程仍可追加正文或取消。

        out = talker.forward(inputs_embeds=tie, attention_mask=mask, use_cache=True,
            output_hidden_states=True, return_dict=True, trailing_text_hidden=initial,
            tts_pad_embed=pad, generation_step=None, past_hidden=None, past_key_values=None)
        graph = model.talker_graph
        prefill = graph.prefill_kv(out.past_key_values)
        graph.set_generation_state(mask, getattr(talker, 'rope_deltas', None))
        past = out.past_hidden
        step = int(out.generation_step)
        eos_id = config.codec_eos_token_id
        suppress = torch.zeros(config.vocab_size, dtype=torch.bool, device=tie.device)
        suppress[max(0,config.vocab_size-1024):] = True
        suppress[eos_id] = False
        token = sample_logits(out.logits[:, -1, :], temperature=.9, top_k=50, top_p=1.,
            do_sample=True, suppress_mask=suppress, suppress_tokens=[eos_id])
        codes, history, buffered = [], [], []
        emitted, per_frame = 0, None
        for position in range(prefill, graph.max_seq_len-1):
            if live.cancel.is_set():
                raise InterruptedError('连续朗读已取消')
            if token.item() == eos_id:
                break
            first = talker.get_input_embeddings()(token.unsqueeze(1))
            predicted = model.predictor_graph.run(torch.cat((past, first), dim=1))
            buffered.append(torch.cat((token.view(1), predicted)).detach())
            history.append(token.detach())
            embeds = [first] + [talker.code_predictor.get_input_embeddings()[i](predicted[i].reshape(1,1)) for i in range(config.num_code_groups-1)]
            value = torch.cat(embeds, dim=1).sum(1,keepdim=True) + next_text(step)
            past = graph.run(value, position=position)
            logits = apply_repetition_penalty(talker.codec_head(past[:, -1, :]).unsqueeze(0), torch.stack(history), 1.05)
            token = sample_logits(logits.squeeze(0), temperature=.9, top_k=50, top_p=1., do_sample=True,
                suppress_mask=suppress, suppress_tokens=None if eos_sent else [eos_id])
            past = past[:, -1:, :].clone()
            step += 1
            if len(buffered) < chunk_size and token.item() != eos_id:
                continue
            new = torch.stack(buffered);buffered=[];codes.append(new)
            flat = torch.cat(codes, dim=0)
            count = flat.shape[0]
            if per_frame is None:
                audio, rate = m.speech_tokenizer.decode({'audio_codes':flat.unsqueeze(0)})
                audio = as_array(audio[0])
                part = audio[emitted:];emitted=len(audio)
                if count >= 25:per_frame=len(audio)/count
            else:
                start = max(0,count-new.shape[0]-25)
                audio, rate = m.speech_tokenizer.decode({'audio_codes':flat[start:].unsqueeze(0)})
                audio = as_array(audio[0])
                part = audio[round((count-start-new.shape[0])*per_frame):]
            if len(part):yield np.asarray(part), rate
        else:
            raise ValueError('连续朗读超过模型上下文，未将部分音频标记为全文完成')
        if not final or not eos_sent:
            raise ValueError('正文尚未结束，语音不应提前完成')
