@echo off
rem Opens the soak window (scripts\soak-gui.ps1).
start "" powershell -NoProfile -ExecutionPolicy Bypass -STA -WindowStyle Hidden -File "%~dp0scripts\soak-gui.ps1"
