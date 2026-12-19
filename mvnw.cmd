@echo off
setlocal

set "MAVEN_VERSION=3.9.9"
set "MAVEN_HOME=%USERPROFILE%\.m2\wrapper\dists\apache-maven-%MAVEN_VERSION%"

if not exist "%MAVEN_HOME%\bin\mvn.cmd" (
    echo Downloading Maven %MAVEN_VERSION%...
    powershell -NoProfile -Command "$ErrorActionPreference='Stop'; $url='https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/3.9.9/apache-maven-3.9.9-bin.zip'; $zip=Join-Path $env:TEMP 'apache-maven-3.9.9-bin.zip'; Invoke-WebRequest -Uri $url -OutFile $zip; $dists=Join-Path $env:USERPROFILE '.m2\wrapper\dists'; New-Item -ItemType Directory -Path $dists -Force | Out-Null; Expand-Archive -Path $zip -DestinationPath $dists -Force; Remove-Item $zip -Force"
    if errorlevel 1 (
        echo Failed to download Maven.
        exit /b 1
    )
)

call "%MAVEN_HOME%\bin\mvn.cmd" %*
