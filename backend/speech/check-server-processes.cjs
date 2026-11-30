'use strict';
const {spawn}=require('node:child_process');
const env=Object.fromEntries(Object.entries(process.env).filter(([key])=>['PATH','SYSTEMROOT','WINDIR','TEMP','TMP','HOME','LANG'].includes(key.toUpperCase())));env.HF_HUB_OFFLINE='1';
const child=spawn('wsl.exe',['-e','env','MAILUO_SPEECH_DEVICE=cpu','/mnt/e/AI/tools/mailuo-speech/venv/bin/python','-u','/mnt/e/mailuo-workbench/backend/speech/qwen_worker.py'],{cwd:require('node:os').tmpdir(),windowsHide:true,env,stdio:['pipe','pipe','pipe']});
child.stdout.on('data',data=>process.stdout.write(data));child.stderr.on('data',data=>process.stderr.write(data));child.on('error',error=>console.error(error.message));child.on('exit',code=>console.log('exit',code));child.stdin.end('{"operation":"health"}\n');
