#!/usr/bin/env bash
# Compila o projeto em bin/. Requer JDK 17+ (testado com 25).
set -e
cd "$(dirname "$0")"
rm -rf bin && mkdir -p bin
CP="lib/jocl-2.0.4.jar"
if command -v javac >/dev/null 2>&1; then
  javac -encoding UTF-8 -d bin -cp "$CP" src/contagem/*.java
else
  # JDK sem o executável javac no PATH: usa o compilador embutido na JVM
  java -m jdk.compiler/com.sun.tools.javac.Main -encoding UTF-8 -d bin -cp "$CP" src/contagem/*.java
fi
echo "Compilado em bin/"
