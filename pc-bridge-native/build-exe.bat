@echo off
cd /d "%~dp0"
if not exist "..\release" mkdir "..\release"
"C:\Windows\Microsoft.NET\Framework64\v4.0.30319\csc.exe" /nologo /optimize+ /target:exe /platform:anycpu /utf8output /reference:System.Web.Extensions.dll /resource:"..\lceda-extension\lceda-part-radar.eext",lceda-part-radar.eext /out:"..\release\PartRadar-Bridge.exe" Program.cs QrSvg.cs
if %ERRORLEVEL% NEQ 0 exit /b 1
echo Built ..\release\PartRadar-Bridge.exe
