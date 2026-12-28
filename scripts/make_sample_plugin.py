#!/usr/bin/env python3
"""Sinh ZIP plugin Paper tối thiểu để kiểm thử ứng dụng build-jar.

Ví dụ:
    python3 scripts/make_sample_plugin.py                  # Maven -> dist/sample-paper-plugin.zip
    python3 scripts/make_sample_plugin.py --type gradle    # Gradle -> dist/sample-paper-plugin-gradle.zip
    python3 scripts/make_sample_plugin.py --in-subfolder   # bọc project trong 1 thư mục con

ZIP tạo ra chứa sẵn pom.xml (hoặc build.gradle), class Java và plugin.yml —
đúng định dạng ứng dụng yêu cầu. Build cần mạng để tải Paper API từ Maven Central.
"""
from __future__ import annotations

import argparse
import zipfile
from pathlib import Path

JAVA_SRC = """package com.example.sample;

import org.bukkit.plugin.java.JavaPlugin;

public final class SamplePlugin extends JavaPlugin {

    @Override
    public void onEnable() {
        getLogger().info("SamplePlugin da duoc bat! (build boi build-jar)");
    }

    @Override
    public void onDisable() {
        getLogger().info("SamplePlugin da tat.");
    }
}
"""

PLUGIN_YML = """name: SamplePlugin
version: '1.0.0'
main: com.example.sample.SamplePlugin
api-version: '1.20'
description: Plugin mau de kiem thu build-jar
author: build-jar
"""

POM_XML = """<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0"
         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 https://maven.apache.org/xsd/maven-4.0.0.xsd">
    <modelVersion>4.0.0</modelVersion>

    <groupId>com.example</groupId>
    <artifactId>sample-plugin</artifactId>
    <version>1.0.0</version>
    <packaging>jar</packaging>

    <name>SamplePlugin</name>

    <properties>
        <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
        <maven.compiler.release>17</maven.compiler.release>
        <paper.api.version>1.20.1-R0.1-SNAPSHOT</paper.api.version>
    </properties>

    <repositories>
        <repository>
            <id>papermc</id>
            <url>https://repo.papermc.io/repository/maven-public/</url>
        </repository>
    </repositories>

    <dependencies>
        <dependency>
            <groupId>io.papermc.paper</groupId>
            <artifactId>paper-api</artifactId>
            <version>${paper.api.version}</version>
            <scope>provided</scope>
        </dependency>
    </dependencies>

    <build>
        <plugins>
            <plugin>
                <groupId>org.apache.maven.plugins</groupId>
                <artifactId>maven-compiler-plugin</artifactId>
                <version>3.11.0</version>
            </plugin>
        </plugins>
    </build>
</project>
"""

BUILD_GRADLE = """plugins {
    id 'java'
}

group = 'com.example'
version = '1.0.0'

repositories {
    mavenCentral()
    maven {
        name = 'papermc'
        url = 'https://repo.papermc.io/repository/maven-public/'
    }
}

dependencies {
    compileOnly 'io.papermc.paper:paper-api:1.20.1-R0.1-SNAPSHOT'
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(17)
    }
}

processResources {
    inputs.property 'version', project.version
    filesMatching('plugin.yml') {
        expand 'version': project.version
    }
}

jar {
    archiveBaseName = 'sample-plugin'
}
"""

SETTINGS_GRADLE = """rootProject.name = 'sample-plugin'
"""


def project_files(build_type: str) -> dict[str, str]:
    base = {
        "src/main/java/com/example/sample/SamplePlugin.java": JAVA_SRC,
        "src/main/resources/plugin.yml": PLUGIN_YML,
    }
    if build_type == "maven":
        base["pom.xml"] = POM_XML
        return base
    base["build.gradle"] = BUILD_GRADLE
    base["settings.gradle"] = SETTINGS_GRADLE
    return base


def main() -> None:
    parser = argparse.ArgumentParser(description="Sinh ZIP plugin mẫu để kiểm thử build-jar.")
    parser.add_argument("--type", choices=["maven", "gradle"], default="maven")
    parser.add_argument("--out", default="")
    parser.add_argument("--in-subfolder", action="store_true",
                        help="Bọc toàn bộ project trong thư mục 'sample-plugin/' bên trong ZIP")
    args = parser.parse_args()

    out = Path(args.out) if args.out else Path("dist") / (
        "sample-paper-plugin.zip" if args.type == "maven" else "sample-paper-plugin-gradle.zip"
    )
    out.parent.mkdir(parents=True, exist_ok=True)

    prefix = "sample-plugin/" if args.in_subfolder else ""
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as zf:
        for arcname, content in project_files(args.type).items():
            zf.writestr(prefix + arcname, content)

    print(f"Đã tạo: {out} ({args.type}" + (", trong thư mục con" if args.in_subfolder else "") + ")")
    print("Bước tiếp: mở ứng dụng, kéo-thả file ZIP này vào trang chủ để build.")


if __name__ == "__main__":
    main()
