@echo off
setlocal
rem One-time setup: lets YF Clips start its own button reader after a restart, without a PC.
set "ADB=C:\Program Files\Unity\Hub\Editor\6000.3.30f1\Editor\Data\PlaybackEngines\AndroidPlayer\SDK\platform-tools\adb.exe"
if not exist "%ADB%" set "ADB=adb"
cd /d "%~dp0"
echo Wachten op de Quest. Sluit hem aan met USB en kies in de headset "Toestaan".
"%ADB%" wait-for-usb-device || goto fail
echo Zet de Quest op. Kies bij elke vraag "Altijd toestaan".
"%ADB%" -d shell pm grant com.yf.clips android.permission.WRITE_SECURE_SETTINGS || goto fail
"%ADB%" -d shell am start -n com.yf.clips/.MainActivity
rem Opens the ADB port only while the app hands over its key; "usb" below closes it again.
"%ADB%" -d tcpip 5555 || goto fail
timeout /t 4 /nobreak >nul
"%ADB%" wait-for-usb-device
"%ADB%" -d shell "logcat -c; am broadcast -n com.yf.clips/.PairReceiver -a pair >/dev/null; i=0; while [ $i -lt 45 ]; do logcat -d -s YfClips | grep -qE 'paired|pair failed' && break; sleep 2; i=$((i+1)); done; logcat -d -s YfClips | grep -q paired"
set "OK=%errorlevel%"
"%ADB%" -d usb
timeout /t 4 /nobreak >nul
if not "%OK%"=="0" goto fail
"%ADB%" wait-for-usb-device
"%ADB%" -d shell "logcat -c; am broadcast -n com.yf.clips/.PairReceiver -a start >/dev/null; i=0; while [ $i -lt 25 ]; do logcat -d -s YfClips | grep -q READY && exit 0; sleep 2; i=$((i+1)); done; exit 1" || goto fail
echo.
echo Klaar. De pc is niet meer nodig: open na een herstart gewoon YF Clips, met wifi aan.
pause
exit /b 0
:fail
echo.
echo Mislukt. Lees de melding hierboven.
pause
exit /b 1
