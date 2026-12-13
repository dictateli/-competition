'use strict';
const {contextBridge, ipcRenderer} = require('electron');
if (process.isMainFrame) contextBridge.exposeInMainWorld('heliuDesktop',{
  platform:process.platform,
  versions:{electron:process.versions.electron,chrome:process.versions.chrome,node:process.versions.node},
  login: request=>ipcRenderer.invoke('heliu:login',request),
  onProgress(callback) {
    const listen=(_event,stage)=>callback(stage);
    ipcRenderer.on('heliu:progress',listen);
    return ()=>ipcRenderer.removeListener('heliu:progress',listen);
  }
});
