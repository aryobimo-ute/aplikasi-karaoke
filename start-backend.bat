@echo off
setlocal
title KaraokeTV Hybrid - Backend Worker

cd /d "%~dp0backend-worker"

if not exist ".venv\Scripts\activate.bat" (
    echo [ERROR] Virtual environment .venv tidak ditemukan di backend-worker\.
    echo Silakan buat dulu dengan: python -m venv .venv ^&^& .venv\Scripts\activate ^&^& pip install -r requirements.txt
    pause
    exit /b 1
)

if not exist ".env" (
    if exist ".env.example" (
        copy /Y ".env.example" ".env" >nul
        echo [INFO] File .env dibuat dari .env.example
    )
)

call ".venv\Scripts\activate.bat"

echo ========================================================
echo   KaraokeTV Hybrid Backend Worker (LAN Port 8000)
echo   Web Remote : http://localhost:8000/
echo   API Docs   : http://localhost:8000/docs
echo ========================================================
echo.

uvicorn app.main:app --host 0.0.0.0 --port 8000
pause
