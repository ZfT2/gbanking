@echo off
setlocal

set "APP_HOME=%~dp0.."
set "LIB=%APP_HOME%\lib"

cd /d "%APP_HOME%" || (
    echo Fehler: Das Anwendungsverzeichnis konnte nicht geoeffnet werden: "%APP_HOME%"
    if not defined GBANKING_GUI_START pause
    exit /b 1
)

where java >nul 2>nul
if errorlevel 1 (
    echo Fehler: Java wurde nicht gefunden.
    echo Bitte installiere Java 17 oder neuer und stelle sicher, dass "java" im PATH verfuegbar ist.
    if not defined GBANKING_GUI_START pause
    exit /b 1
)

java -version 2>&1 | findstr /r /c:"version \"1[7-9]\." /c:"version \"[2-9][0-9]\." >nul
if errorlevel 1 (
    echo Fehler: Es wurde kein Java 17 oder neuer erkannt.
    if not defined GBANKING_GUI_START pause
    exit /b 1
)

java -XshowSettings:properties -version 2>&1 | findstr /r /c:"os.arch = amd64" /c:"os.arch = x86_64" >nul
if errorlevel 1 (
    echo Fehler: Fuer diese Version ist ein 64-Bit-x86-Java erforderlich.
    if not defined GBANKING_GUI_START pause
    exit /b 1
)

java --module-path "%LIB%" --add-modules javafx.controls -cp "%LIB%\*" de.zft2.gbanking.GBanking %*
set "EXIT_CODE=%ERRORLEVEL%"

if not "%EXIT_CODE%"=="0" (
    echo.
    echo Die Anwendung wurde mit Fehlercode %EXIT_CODE% beendet.
    if not defined GBANKING_GUI_START pause
)

endlocal & exit /b %EXIT_CODE%
