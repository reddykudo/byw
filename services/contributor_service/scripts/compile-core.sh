#!/bin/sh
# Compile the inner layers independently so a framework import cannot slip through Maven's full classpath.
set -eu
cd "$(dirname "$0")/.."
mkdir -p target
output=$(mktemp -d target/core-compile.XXXXXX)
source_root=src/main/java/in/byw/contributor
javac --release 21 --limit-modules java.base -classpath "$output" -sourcepath "$output" \
    -d "$output" "$source_root"/domain/*.java "$source_root"/*/domain/*.java
javac --release 21 --limit-modules java.base -classpath "$output" -sourcepath "$output" \
    -d "$output" "$source_root"/application/*.java "$source_root"/*/application/*.java
