@echo off
rem Uso:
rem   run.bat <arquivo.txt> <palavra> [threads]
rem   run.bat benchmark [opcoes]      (ex.: run.bat benchmark --threads 1,2,4 --locais 64,256)
rem   run.bat gui
cd /d "%~dp0"
if not exist bin call build.bat
set CP=bin;lib\jocl-2.0.4.jar
if /i "%~1"=="benchmark" goto benchmark
if /i "%~1"=="gui" goto gui
java -cp "%CP%" contagem.Main %*
goto :eof

:benchmark
rem Repassa todos os argumentos depois de "benchmark" sem passar pelo %%1..%%9 do cmd,
rem que quebraria listas com virgula (1,2,4) em varios argumentos.
set "ARGS=%*"
set "ARGS=%ARGS:*benchmark=%"
java -Xmx3g -cp "%CP%" contagem.Benchmark %ARGS%
goto :eof

:gui
java -cp "%CP%" contagem.InterfaceSwing
goto :eof
