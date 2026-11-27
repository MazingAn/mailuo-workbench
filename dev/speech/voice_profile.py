"""每次生成只使用一份公司声线快照，不接受对话内容改变声线。"""
STYLE = '用自然清晰的普通话朗读，语速稍快，语气干练，句尾利落。'
VOICES = {
    'vivian': 'Vivian · 明亮女声', 'serena': 'Serena · 温和女声',
    'uncle_fu': 'Uncle Fu · 稳重男声', 'dylan': 'Dylan · 清朗男声', 'eric': 'Eric · 活力男声',
}


def resolve_voice(request):
    configured = request.get('voice')
    if configured is None:
        configured = dict(id='qwen3-vivian-workplace-v1', speaker='vivian', version=1, instruction=STYLE)
    speaker, version = configured.get('speaker'), configured.get('version')
    if speaker not in VOICES or type(version) is not int or version < 1:
        raise ValueError('公司音色配置无效，不能回退为其他音色')
    profile = f'qwen3-{speaker}-workplace-v{version}'
    if version == 1 and configured.get('id') == f'qwen3-{speaker}-preview-v1':
        profile = configured['id']
    if configured.get('id') != profile or configured.get('instruction') != STYLE:
        raise ValueError('公司音色版本或朗读风格不一致')
    return dict(id=profile, speaker=speaker, label=VOICES[speaker], version=version, instruction=STYLE)
