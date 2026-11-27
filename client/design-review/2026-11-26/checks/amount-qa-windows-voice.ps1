Add-Type -AssemblyName System.Speech
[Console]::InputEncoding = [Text.UTF8Encoding]::new($false)
[Console]::OutputEncoding = [Text.UTF8Encoding]::new($false)
$voice = [System.Speech.Synthesis.SpeechSynthesizer]::new()
$voice.SelectVoice('Microsoft Huihui Desktop')
$format = [System.Speech.AudioFormat.SpeechAudioFormatInfo]::new(24000,
  [System.Speech.AudioFormat.AudioBitsPerSample]::Sixteen, [System.Speech.AudioFormat.AudioChannel]::Mono)
function Write-Frame($frame) { [Console]::WriteLine(($frame | ConvertTo-Json -Compress)); [Console]::Out.Flush() }
$job = $null
while ($null -ne ($line = [Console]::ReadLine())) {
  try {
    $request = $line | ConvertFrom-Json
    switch ($request.operation) {
      'warmup-tts' { Write-Frame @{ok=$true; device='cpu'} }
      'synthesize-live' {
        $job = $request
        Write-Frame @{ok=$true; done=$false; ready=$true; voiceProfile=$job.voice.id}
      }
      'append-speech' {}
      'finish-speech' {
        if (!$job -or $request.requestId -ne $job.requestId) { throw 'unexpected finish' }
        $target = [IO.MemoryStream]::new()
        $voice.SetOutputToAudioStream($target, $format)
        $voice.Speak($request.text)
        $voice.SetOutputToNull()
        $pcm = $target.ToArray()
        $target.Dispose()
        $seq = 0
        for ($offset = 0; $offset -lt $pcm.Length; $offset += 8192) {
          $size = [Math]::Min(8192, $pcm.Length - $offset)
          Write-Frame @{ok=$true; done=$false; sequence=$seq; sampleRate=24000; voiceProfile=$job.voice.id; pcm=[Convert]::ToBase64String($pcm,$offset,$size)}
          $seq++
        }
        Write-Frame @{ok=$true; done=$true; frames=$seq; samples=[int]($pcm.Length/2); sampleRate=24000; voiceProfile=$job.voice.id; generationSessions=1; textComplete=$true; textCharacters=$request.text.Length}
        $job = $null
      }
      'cancel' { if ($job) { Write-Frame @{ok=$true; done=$true; cancelled=$true}; $job=$null } }
      default { throw 'unexpected operation' }
    }
  } catch { Write-Frame @{ok=$false; done=$true; error=$_.Exception.Message} }
}
