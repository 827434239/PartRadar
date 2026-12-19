@echo off
chcp 65001 >nul
title PartRadar 立创料盘雷达 - 电脑桥接服务
cd /d "%~dp0"
echo 正在启动 PartRadar 电脑桥接服务 (端口 18920)...
echo 启动后将自动打开配对二维码控制台，请保持本窗口不要关闭。
start "" "http://127.0.0.1:18920/"
node server.js
pause
