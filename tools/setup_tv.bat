@echo off
chcp 65001 >nul
REM 简桌面 · 一键配置（Windows）
REM 用法：把三个 APK 和本文件放同一目录，双击运行；或在命令行执行  setup_tv.bat 电视IP
setlocal enabledelayedexpansion
set L=com.jianzhuomian.launcher
set Q=com.jianzhuomian.quiz
set M=com.jianzhuomian.manager
set GUARD=%L%/%L%.GuardAccessibilityService

where adb >nul 2>nul || (echo 没有找到 adb，请先安装 Android Platform Tools 并加入 PATH。& pause & exit /b 1)

if not "%~1"=="" (
  echo 连接电视 %~1 ...
  adb connect %~1:5555 || (echo 连接失败，请确认电视已开启网络调试、与电脑同一局域网。& pause & exit /b 1)
)
adb wait-for-device

echo.
echo == 安装应用 ==
for %%P in (launcher quiz manager) do (
  set APK=
  if exist "%%P-release.apk" set APK=%%P-release.apk
  if exist "%%P.apk" set APK=%%P.apk
  if defined APK (
    adb install -r -g "!APK!" >nul 2>nul || adb install -r "!APK!" >nul 2>nul && echo   OK %%P || echo   ! %%P 安装失败
  ) else (
    echo   ! 未找到 %%P 的 APK，跳过
  )
)

echo.
echo == 授予权限 / 开启守护 / 设默认桌面 ==
adb shell appops set %Q% SYSTEM_ALERT_WINDOW allow >nul 2>nul && echo   OK 悬浮窗
REM 无障碍：追加到已开启的服务后面，不覆盖电视上原有的无障碍服务
set CUR=
for /f "delims=" %%A in ('adb shell settings get secure enabled_accessibility_services 2^>nul') do set CUR=%%A
set NEW=%GUARD%
if defined CUR if /i not "!CUR!"=="null" (
  echo !CUR! | find /i "%GUARD%" >nul && set NEW=!CUR! || set NEW=!CUR!:%GUARD%
)
adb shell settings put secure enabled_accessibility_services "!NEW!" >nul 2>nul
adb shell settings put secure accessibility_enabled 1 >nul 2>nul && echo   OK 无障碍守护
adb shell cmd package set-home-activity %L%/.HomeActivity >nul 2>nul && echo   OK 默认桌面 || echo   ! 此机型需手动设默认桌面

echo.
echo 完成。最后手动一步：电视 设置 - 应用/自启动管理，把三个应用加入自启动/后台白名单。
pause
