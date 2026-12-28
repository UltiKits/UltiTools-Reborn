#!/bin/bash
set -euo pipefail
root=$(cd "$(dirname "$0")" && pwd)
main=${1:?path to the UltiTools jar}
libs=${2:?Paper bundle libraries directory}
out=${3:?output directory}
mkdir -p "$out"
classpath="$main:$(find "$libs" -name '*.jar' -print | sort | paste -sd: -)"
for kind in module external; do
    case $kind in module) jarname=HarborModule.jar; name=harborm ;; external) jarname=HarborExternal.jar; name=harborx ;; esac
    src="$root/$kind"
    work=$(mktemp -d)
    mkdir "$work/classes"
    sed "s/^package demo.harbor.external;/package demo.harbor.$kind;/;s/alias = \"harborx\"/alias = \"$name\"/" \
        "$root/PreviewCommand.java" > "$work/PreviewCommand.java"
    javac -encoding UTF-8 -proc:none --release 25 -parameters -classpath "$classpath" -d "$work/classes" "$work/PreviewCommand.java" "$src"/*.java
    jar --create --file "$out/$jarname" -C "$work/classes" . -C "$src" plugin.yml
    jar tf "$out/$jarname"
done
if [[ $# -ge 4 ]]; then
    work=$(mktemp -d)
    mkdir -p "$work/classes" "$out/control"
    javac -encoding UTF-8 -proc:none --release 25 -parameters -classpath "$4:${classpath#*:}" -d "$work/classes" \
        "$root/control/ControlCommand.java" "$root/external/PanelPlugin.java"
    jar --create --file "$out/control/HarborExternal.jar" -C "$work/classes" . -C "$root/external" plugin.yml
    jar tf "$out/control/HarborExternal.jar"
fi
