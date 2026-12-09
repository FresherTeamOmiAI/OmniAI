@echo off
rem Phuong an du phong: phuc vu anh san pham local o cong 8093 khi khong dung Supabase Storage (decisions #92, #97).
rem Backend dat SUPABASE_URL=http://localhost:8093. run-all.bat chi bat script nay khi SUPABASE_URL la localhost.
setlocal
call "%~dp0_env.bat"
title OmniAI - Images
cd /d "%ROOT%"
if "%IMAGES_PORT%"=="" set "IMAGES_PORT=8093"
if not exist "shared\catalog\real\images\*.webp" (
  echo [canh bao] Chua co anh. Tai 1 lan: python tools\catalog\local_images.py fetch  ^(~7 phut, can Pillow^)
)
python tools\catalog\local_images.py serve --port %IMAGES_PORT%
