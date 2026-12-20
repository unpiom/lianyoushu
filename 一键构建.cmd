@echo off
setlocal
chcp 65001 >nul
pushd "%~dp0" || exit /b 1
echo 正在构建练有数，请等待签名和校验完成...
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0build.ps1" -Offline
if errorlevel 1 goto failed
copy /b /y "练有数.apk" "lianyoushu.apk" >nul
if errorlevel 1 goto failed
echo 已更新 练有数.apk 和 lianyoushu.apk
echo 如需覆盖安装，请只连接一台已授权 USB 调试的手机。
choice /C NY /N /M "按 N 结束，按 Y 覆盖安装到手机 [N/Y] "
if errorlevel 3 goto failed
if not errorlevel 2 goto done
set "adb=.build\sdk\platform-tools\adb.exe"
if not exist "%adb%" set "adb=adb.exe"
set "ANDROID_SERIAL="
"%adb%" install -r "lianyoushu.apk"
if errorlevel 1 goto installfailed
echo 手机安装成功。
goto done
:installfailed
echo 手机安装失败，本地 APK 已更新。请检查连接和授权，勿卸载原应用。
goto error
:failed
echo 操作未完成，请查看上方错误信息。
:error
pause
popd
exit /b 1
:done
popd
exit /b 0
