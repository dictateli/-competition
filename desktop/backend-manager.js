'use strict';

const { spawn } = require('node:child_process');
const fs = require('node:fs');
const path = require('node:path');
const readline = require('node:readline');

const stages = {
  CHECKING: [20, '正在核对账号'],
  VERIFIED: [35, '账号已验证，正在启动后端'],
  PREPARED: [55, '正在加载业务服务'],
  STARTED: [75, '正在初始化工作空间']
};

class BackendManager {
  constructor({ backendDir, workDir, logFile }) {
    this.backendDir = backendDir;
    this.workDir = workDir;
    this.logFile = logFile;
    this.child = null;
    this.apiBase = '';
  }

  start(credentials, port, progress) {
    if (this.child) throw new Error('本地服务正在启动，请稍后重试');
    const jar = path.join(this.backendDir, 'app.jar');
    if (!fs.existsSync(jar)) throw new Error('未找到本地后端运行包');
    fs.mkdirSync(this.workDir, {recursive:true});
    const java = path.join(this.backendDir,'jdk-17','bin',process.platform === 'win32' ? 'java.exe' : 'java');
    const log = fs.openSync(this.logFile, 'a');
    let child;
    try {
      child = spawn(fs.existsSync(java) ? java : 'java',
        ['-Dfile.encoding=UTF-8','-jar',jar,'--heliu.desktop-login','--server.address=127.0.0.1','--server.port='+port],
        {cwd:this.workDir, windowsHide:true, stdio:['pipe','pipe',log]});
    } finally { fs.closeSync(log); }
    this.child = child;
    const lines = readline.createInterface({input:child.stdout});
    return new Promise((resolve,reject) => {
      let verified = false, failure = '', settled = false;
      const timeout = setTimeout(() => { failure='本地服务启动超时，请重试'; child.kill(); },150000);
      const finish = (err, value) => {
        if (settled) return;
        settled=true; clearTimeout(timeout);
        if (err) reject(new Error(err)); else resolve(value);
      };
      child.once('error', () => {
        this.child=null;
        finish('无法运行内置 Java，请检查安装文件');
      });
      child.once('close', () => {
        if (this.child === child) { this.child=null; this.apiBase=''; }
        finish(failure || '本地服务已停止，请重试或查看 backend.log');
      });
      lines.on('line', line => {
        if (!line.startsWith('HELIU_DESKTOP ')) {
          // The pipe carries application logs and stage markers, never credentials.
          try { fs.appendFileSync(this.logFile,line+'\n'); } catch { /* logging is optional */ }
          return;
        }
        const [stage,arg] = line.slice('HELIU_DESKTOP '.length).trim().split(' ');
        if (stage==='REJECTED') {
          failure = arg==='409' ? '账号已被占用' : arg==='401' ? '账号或密码错误' : '请检查账号和密码';
        } else if (stage==='READY' && verified && Number(arg)>0 && Number(arg)<=65535) {
          this.apiBase='http://127.0.0.1:'+Number(arg)+'/api/v1';
          progress(84,'本地后端已就绪');
          finish(null,this.apiBase);
        } else if (stages[stage]) {
          if (stage==='VERIFIED') verified=true;
          progress(...stages[stage]);
        }
      });
      child.stdin.on('error', () => {});
      child.stdin.write(JSON.stringify(credentials) + '\n', 'utf8');
    });
  }

  async stop() {
    const child = this.child;
    if (!child || child.exitCode!==null || child.signalCode) return;
    await new Promise(resolve=>{
      const timer=setTimeout(()=>{if(child.exitCode===null) child.kill('SIGKILL');},4000);
      child.once('close',()=>{clearTimeout(timer); resolve();});
      child.stdin.end();
    });
  }
}

module.exports = { BackendManager };
