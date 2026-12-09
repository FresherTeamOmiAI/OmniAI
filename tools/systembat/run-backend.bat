@echo off
rem Chay backend Spring Boot o cong 8080. Can ha tang Docker dang chay (infra-up.bat).
setlocal
call "%~dp0_env.bat"
title OmniAI - Backend
cd /d "%ROOT%\backend"
docker compose -f "%ROOT%\docker-compose.yml" ps --status running postgres 2>nul | find "postgres" >nul
if errorlevel 1 (
  echo [canh bao] Postgres chua chay - backend se loi ket noi DB. Chay infra-up.bat truoc.
)
rem Log ghi them ra logs\backend.log: bo test trinh duyet doc ma OTP (OTP_SENDER=log) va so token tu day (T-58.4).
if not exist "%ROOT%\logs" mkdir "%ROOT%\logs"
if not defined LOGGING_FILE_NAME set "LOGGING_FILE_NAME=%ROOT%\logs\backend.log"
echo Backend: http://localhost:8080/actuator/health   (log: %LOGGING_FILE_NAME%)
call "%ROOT%\mvnw.cmd" spring-boot:run
