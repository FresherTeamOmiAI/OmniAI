@echo off
rem Bo test trinh duyet dau-cuoi (Playwright, T-58.4). Chay tren he thong THAT dang bat:
rem   run-all.bat (backend + ai-brain + web + 2 simulator), backend chay OTP_SENDER=log.
rem Cach dung:
rem   run-ui-tests.bat                      chay het (tru TC-35-07 can tat ai-brain)
rem   run-ui-tests.bat e2e\us53-marketplace-orders.spec.ts   chay 1 file
rem   run-ui-tests.bat --brain-down         chay TC-35-07: TAT cua so AI Brain truoc, xong bat lai
rem Bao cao HTML: web\playwright-report\index.html. Trinh duyet: Edge co san (PW_CHANNEL=msedge).
setlocal
call "%~dp0_env.bat"
title OmniAI - UI tests
set "BACKEND_LOG=%ROOT%\logs\backend.log"
set "BRAIN_LOG=%ROOT%\logs\brain.log"
if "%PW_CHANNEL%"=="" set "PW_CHANNEL=msedge"

curl -s -o nul -f http://localhost:8080/actuator/health || (echo [loi] Backend chua chay ^(run-backend.bat^). & goto :fail)
curl -s -o nul -f http://localhost:5173/ || (echo [loi] Web chua chay ^(run-web.bat^). & goto :fail)
curl -s -o nul http://localhost:8090/ui || (echo [loi] Simulator TikTok chua chay. & goto :fail)
curl -s -o nul http://localhost:8091/ui || (echo [loi] Simulator Shopee chua chay. & goto :fail)
if not exist "%BACKEND_LOG%" (echo [loi] Khong thay %BACKEND_LOG%: chay lai run-backend.bat ban moi ^(ghi log ra file^). & goto :fail)

cd /d "%ROOT%\web"
if not exist node_modules\@playwright\test (call npm install || goto :fail)

if /i "%~1"=="--brain-down" (
  curl -s -o nul -f http://localhost:8000/health && (echo [loi] AI Brain van dang chay: tat cua so AI Brain truoc. & goto :fail)
  set "UI_BRAIN_DOWN=1"
  call npx playwright test e2e/us35-brain-down.spec.ts
  goto :done
)
curl -s -o nul -f http://localhost:8000/health || (echo [loi] AI Brain chua chay ^(run-brain.bat^). & goto :fail)
call npx playwright test %*

:done
set "CODE=%ERRORLEVEL%"
echo.
echo Bao cao: %ROOT%\web\playwright-report\index.html   (npx playwright show-report)
call "%~dp0_pause.bat"
exit /b %CODE%

:fail
call "%~dp0_pause.bat"
exit /b 1
