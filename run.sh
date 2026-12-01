#!/usr/bin/env bash
# Uso:
#   ./run.sh <arquivo.txt> <palavra> [threads]   -> executa os três métodos
#   ./run.sh benchmark [opções]                   -> bateria completa + CSV + gráficos
#   ./run.sh gui                                  -> interface Swing com os gráficos
cd "$(dirname "$0")"
[ -d bin ] || ./build.sh
CP="bin:lib/jocl-2.0.4.jar"
# Java 22+ avisa sobre System.loadLibrary da JOCL; esta flag libera o acesso nativo
NA=""; java --enable-native-access=ALL-UNNAMED -version >/dev/null 2>&1 && NA="--enable-native-access=ALL-UNNAMED"
case "$1" in
  benchmark) shift; exec java $NA -Xmx3g -cp "$CP" contagem.Benchmark "$@" ;;
  gui)       exec java $NA -cp "$CP" contagem.InterfaceSwing ;;
  *)         exec java $NA -cp "$CP" contagem.Main "$@" ;;
esac
