My Object Note: SQLite JDBC runtime dependency

Version: org.xerial:sqlite-jdbc:3.54.1.0
File: sqlite-jdbc-3.54.1.0.jar (default JAR, with native libraries)
Official release: https://github.com/xerial/sqlite-jdbc/releases/tag/3.54.1.0
Download: https://github.com/xerial/sqlite-jdbc/releases/download/3.54.1.0/sqlite-jdbc-3.54.1.0.jar
SHA-256: f8dce420a6016278497f4f0560f65602b9db858de141b541cf91a4644ebe4639
Official checksums: checksums_sha256.txt (retained as downloaded)
License: LICENSE-sqlite-jdbc.txt (retained as downloaded)
Bundled third-party license: LICENSE-zentus.txt (extracted from the official JAR)

This JAR includes Windows x64 and macOS x86_64 / aarch64 native libraries.
Carry this lib folder with the project to the school's Mac; no download is
performed by run.bat or run.sh. JDK 11+ is required by the application.
The native library is extracted to the OS temporary directory by the driver.
This version uses java.util.logging when SLF4J is absent; no SLF4J JAR is required.
Do not mix multiple SQLite JDBC versions in this folder.
Do not substitute the without-natives or sources JAR.

Windows classpath: "build;lib/*"
Mac classpath: "build:lib/*"
Only the exact distribution JAR above is exempted from *.jar in .gitignore.
Personal data, databases and backups belong in data/ and must not enter Git.
