'use strict';

// 预加载脚本：以安全方式（contextBridge）暴露少量桌面端信息给页面。
// 前端本身不需要这些信息即可运行，这里仅用于可能的“桌面版”标识与调试。

const { contextBridge } = require('electron');

contextBridge.exposeInMainWorld('heliuDesktop', {
  platform: process.platform,
  versions: {
    electron: process.versions.electron,
    chrome: process.versions.chrome,
    node: process.versions.node
  }
});
