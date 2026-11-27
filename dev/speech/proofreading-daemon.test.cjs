'use strict';
const test=require('node:test'),assert=require('node:assert/strict'),{spawn}=require('node:child_process'),path=require('node:path');
test('父进程管道关闭时回收原生模型子进程',{timeout:8000},async()=>{
 const supervisor=spawn(process.execPath,[path.join(__dirname,'proofreading-daemon.cjs'),process.execPath,'-e','setInterval(()=>{},1000)'],{windowsHide:true,stdio:['pipe','pipe','pipe']});
 let text='';const pid=await new Promise((resolve,reject)=>{supervisor.stdout.on('data',chunk=>{text+=chunk;if(text.includes('\n'))resolve(JSON.parse(text.trim()).childPid)});supervisor.on('error',reject)});
 assert.ok(pid>0);process.kill(pid,0);const ended=new Promise(resolve=>supervisor.once('exit',resolve));supervisor.stdin.end();await ended;
 assert.throws(()=>process.kill(pid,0));
});
