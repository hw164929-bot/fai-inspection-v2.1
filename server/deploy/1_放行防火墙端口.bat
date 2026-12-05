@echo off
netsh advfirewall firewall delete rule name="FAI_Inspection_8080" >nul 2>&1
netsh advfirewall firewall add rule name="FAI_Inspection_8080" dir=in action=allow protocol=TCP localport=8080
echo 已放行 8080 端口！
pause
