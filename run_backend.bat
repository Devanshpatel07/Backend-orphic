@echo off
setlocal EnableDelayedExpansion
echo Starting Orphic Task Manager Backend...

for %%I in ("%~dp0.") do set "BACKEND_DIR=%%~nxI"
for %%I in ("%~dp0..") do set "PARENT_DIR=%%~fI"
set "WORK_DIR=%~dp0"

rem Maven fails when the working path contains '#' (e.g. E:\C#\...).
rem Map the parent folder to a free drive letter via SUBST when needed.
set "PATH_CHECK=%WORK_DIR%"
if not "%PATH_CHECK:#=%"=="%PATH_CHECK%" (
    set "DRIVE="
    for /f "tokens=1" %%D in ('subst ^| findstr /I /E /C:"=> %PARENT_DIR%"') do (
        set "M=%%D"
        set "DRIVE=!M:~0,2!"
    )
    if not defined DRIVE (
        for %%L in (O P Q R S T U V W X Y Z) do (
            if not defined DRIVE if not exist %%L:\ (
                subst %%L: "%PARENT_DIR%" && set "DRIVE=%%L:"
            )
        )
    )
    if not defined DRIVE (
        echo Could not map a clean drive letter for path containing '#'.
        exit /b 1
    )
    cd /d "!DRIVE!\!BACKEND_DIR!"
) else (
    cd /d "%WORK_DIR%"
)

if exist ".env" (
    for /f "usebackq eol=# tokens=1,* delims==" %%A in (".env") do (
        if not "%%~A"=="" set "%%~A=%%~B"
    )
)

echo Checking and freeing port 8080...
for /f "tokens=5" %%a in ('netstat -aon ^| findstr ":8080 " ^| findstr "LISTENING"') do (
    echo Terminating process PID %%a listening on port 8080...
    taskkill /F /PID %%a 2>nul
)

rem Default local MySQL settings (used when DATABASE_URL is not set in .env)
if not defined SPRING_PROFILE set SPRING_PROFILE=dev
if not defined DB_HOST set DB_HOST=localhost
if not defined DB_PORT set DB_PORT=3306
if not defined DB_NAME set DB_NAME=employee_management
if not defined DB_USERNAME set DB_USERNAME=root
if not defined DB_PASSWORD set DB_PASSWORD=Devansh@2004

set "INTELLIJ_MVN=C:\Program Files\JetBrains\IntelliJ IDEA 2026.1.4\plugins\maven\lib\maven3\bin\mvn.cmd"

where mvn >nul 2>&1
if %errorlevel%==0 (
    echo Using System Maven...
    call mvn spring-boot:run -Dmaven.test.skip=true
) else if exist "%INTELLIJ_MVN%" (
    echo Using IntelliJ Bundled Maven...
    call "%INTELLIJ_MVN%" spring-boot:run -Dmaven.test.skip=true
) else (
    echo Maven not found. Install Maven or add it to PATH.
    exit /b 1
)
