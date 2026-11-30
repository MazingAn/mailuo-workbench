'use strict';
// JVM退出会关闭stdin；据此回收原生GPU子进程，避免调试停止后遗留模型占用。
const {spawn}=require('node:child_process');
const [program,...args]=process.argv.slice(2);
if(!program)process.exit(2);
const child=spawn(program,args,{windowsHide:true,stdio:['ignore','ignore','inherit']});
let stopping=false;
const stop=()=>{if(stopping)return;stopping=true;child.kill();};
child.once('spawn',()=>process.stdout.write(JSON.stringify({childPid:child.pid})+'\n'));
child.once('error',error=>{console.error('语音纠正进程启动失败：'+error.message);process.exit(1)});
child.once('exit',code=>process.exit(stopping?0:code??1));
process.stdin.resume();process.stdin.once('end',stop);process.stdin.once('close',stop);
process.once('SIGTERM',stop);process.once('SIGINT',stop);
process.once('uncaughtException',error=>{console.error(error.message);stop()});
