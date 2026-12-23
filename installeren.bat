@echo off
setlocal
rem Installs YF Clips and starts the button reader.
set "ADB=C:\Program Files\Unity\Hub\Editor\6000.3.30f1\Editor\Data\PlaybackEngines\AndroidPlayer\SDK\platform-tools\adb.exe"
if not exist "%ADB%" set "ADB=adb"
cd /d "%~dp0"
echo Wachten op de Quest. Sluit hem aan met USB en kies in de headset "Toestaan".
"%ADB%" wait-for-usb-device || goto fail
"%ADB%" -d install -r YF-Clips.apk || goto fail
rem Reads along with the controllers as the adb shell user; stops when the Quest restarts.
"%ADB%" -d shell "pkill -f '^yfclips-keys'; P=$(pm path com.yf.clips | cut -d: -f2); CLASSPATH=$P nohup setsid app_process / --nice-name=yfclips-keys com.yf.clips.KeyReader >/data/local/tmp/yfclips.log 2>&1 </dev/null & sleep 3; pgrep -f '^yfclips-keys' >/dev/null" || goto fail
echo.
echo Klaar. De kabel mag eruit. Doe dit opnieuw na elke herstart van de Quest.
pause
exit /b 0
:fail
echo.
echo Mislukt. Lees de melding hierboven.
pause
exit /b 1
