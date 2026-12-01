@echo off
rem Compila o projeto em bin\. Requer JDK 17+ com javac no PATH.
cd /d "%~dp0"
if exist bin rmdir /s /q bin
mkdir bin
javac -encoding UTF-8 -d bin -cp "lib\jocl-2.0.4.jar" src\contagem\*.java && echo Compilado em bin\
