@echo off
rem Allows the phone to reach the PC program (UDP 20778). Right-click > Run as administrator.
net session >nul 2>&1
if errorlevel 1 (
  echo Please right-click this file and choose "Run as administrator".
  pause
  exit /b 1
)
netsh advfirewall firewall delete rule name="Bitmo" >nul 2>&1
netsh advfirewall firewall add rule name="Bitmo" dir=in action=allow protocol=UDP localport=20778 profile=any
echo.
echo Done. UDP 20778 is allowed on Private, Public and Domain networks.
echo (Windows treats a USB-tethering network as Public, which is why this is needed.)
pause
