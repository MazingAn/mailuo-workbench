'use strict';
// Protocol fixture for repeated UI state checks. Never a production speech engine.
const readline=require('node:readline');let sequence=0;
const wav=Buffer.alloc(3244);wav.write('RIFF');wav.writeUInt32LE(3236,4);wav.write('WAVEfmt ',8);wav.writeUInt32LE(16,16);wav.writeUInt16LE(1,20);wav.writeUInt16LE(1,22);wav.writeUInt32LE(16000,24);wav.writeUInt32LE(32000,28);wav.writeUInt16LE(2,32);wav.writeUInt16LE(16,34);wav.write('data',36);wav.writeUInt32LE(3200,40);
readline.createInterface({input:process.stdin}).on('line',line=>{const request=JSON.parse(line);let result={};if(request.operation==='recognize')result={text:'第'+(++sequence)+'次语音识别',model:'ui-protocol-fixture',elapsedMs:1};if(request.operation==='health')result={device:'cpu',cudaAvailable:false,offline:true};if(request.operation==='synthesize')result={audio:wav.toString('base64'),sampleRate:16000,model:'ui-protocol-fixture',elapsedMs:1};process.stdout.write(JSON.stringify({ok:true,...result})+'\n')});
