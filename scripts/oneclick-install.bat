@echo off
setlocal
rem 一键打包并安装 NpuCoursePro 正式版到已连接的手机
rem 签名参数位于用户级 %USERPROFILE%\.gradle\gradle.properties(NPUCOURSE_RELEASE_* 四项)

set "ADB=adb"
where adb >nul 2>nul || set "ADB=D:\Android\Sdk\platform-tools\adb.exe"

echo ==^> 构建 release APK...
call gradlew.bat :app:assembleRelease --console=plain
if errorlevel 1 (
    echo [错误] 构建失败
    exit /b 1
)

set "APK=app\build\outputs\apk\release\app-release.apk"
if not exist "%APK%" (
    echo [错误] 未找到产物: %APK%
    exit /b 1
)

echo ==^> 安装到手机(覆盖安装,保留数据)...
%ADB% install -r "%APK%"
if errorlevel 1 (
    echo [错误] 安装失败:请检查手机已连接、USB 调试已授权、屏幕已解锁
    exit /b 1
)

echo ==^> 启动应用...
%ADB% shell monkey -p com.example.npucourse -c android.intent.category.LAUNCHER 1 >nul
echo 完成。
endlocal
