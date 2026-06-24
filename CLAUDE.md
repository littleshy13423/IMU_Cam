# IMU_Cam

## Build

This project requires **JDK 21** for building. The system JDK 17 or the VS Code extension JDK (`jbr-21`) will **not** work — the VS Code JDK is a minimal distribution missing `jlink`.

### Building the APK

```bash
JAVA_HOME=/home/carl/programs/jdk-21.0.7+6 ./gradlew assembleDebug
```

The debug APK is output to `app/build/outputs/apk/debug/app-debug.apk`.
