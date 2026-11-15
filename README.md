# 캐넥트 앱

Kotlin Multiplatform + Compose Multiplatform으로 Android와 iOS가 화면·로직을 공유하는 개인 프로젝트입니다. 현재는 공통 시작 화면과 플랫폼 실행부를 준비한 단계이며, 로그인·차트 검색·서버 연동은 아직 구현하지 않았습니다.

## 프로젝트 구조

```text
androidApp/                   Android 앱, Manifest, 앱 ID, MainActivity
composeApp/src/commonMain/    Android·iOS 공통 Compose 화면과 로직
composeApp/src/iosMain/       Compose 화면을 iOS에 연결하는 진입점
iosApp/                      SwiftUI 실행부, Xcode 프로젝트, 서명 설정
gradle/libs.versions.toml     라이브러리·플러그인 버전
```

공통 UI는 `composeApp/src/commonMain/kotlin/com/wcwdfu/cannect/App.kt`에서 시작합니다. 플랫폼 전용 구현이 필요하면 `composeApp/src/androidMain` 또는 `composeApp/src/iosMain`에 추가합니다. Android 앱은 AGP의 내장 Kotlin 지원을 사용하고, 공유 모듈은 공식 `com.android.kotlin.multiplatform.library` 플러그인을 사용합니다.

## 개발 환경

| 항목 | 버전 |
| --- | --- |
| Kotlin | 2.4.21 |
| Compose Multiplatform | 1.12.2 |
| Compose Material 3 | 1.9.0 (안정 버전) |
| Android Gradle Plugin | 9.3.1 |
| Gradle Wrapper | 9.5.0, 배포본 SHA-256 검증 |
| Java | JDK 25 (Android Studio 포함 JBR), JVM 바이트코드 17 |
| Android | 최소 API 24, compile/target API 37 |
| iOS | 최소 15.0, iPhone ARM64·Apple Silicon 시뮬레이터 |

## Windows에서 Android 개발

이 PC에는 Android Studio Rabbit 2 Patch 1을 공식 Windows ZIP 배포본으로 `C:\Users\user\AppData\Local\Programs\android-studio`에 설치했습니다. 시작 메뉴의 Android Studio 바로가기로 실행할 수 있으며, Kotlin Multiplatform IDE 플러그인도 설치되어 있습니다. 개발용 가상 기기는 `medium_phone` (Android API 36)입니다. 앱의 compile/target API와 테스트 기기의 API는 서로 달라도 됩니다.

1. Android Studio에서 이 저장소의 **루트 폴더**를 엽니다. `androidApp` 하위 폴더만 열지 않습니다.
2. Gradle JDK는 Android Studio에 포함된 JBR 25를 사용합니다. `gradle/gradle-daemon-jvm.properties`가 데몬 JDK 25를 지정하며, 다른 PC에서는 해당 JDK가 없으면 자동으로 다운로드할 수 있습니다.
3. SDK Manager에 Android SDK Platform 37 (`platforms;android-37.0`), Build-Tools 36.0.0, Platform-Tools가 있는지 확인합니다.
4. Gradle Sync가 끝나면 `androidApp` 실행 구성을 선택하고 에뮬레이터 또는 USB 디버깅을 켠 실제 기기에서 실행합니다.

이 PC의 SDK 경로는 Git에서 제외된 `local.properties`에 설정되어 있습니다. 다른 PC에서는 Android Studio가 해당 PC의 경로로 생성하게 합니다.

PowerShell 빌드:

```powershell
$env:JAVA_HOME = 'C:\Users\user\AppData\Local\Programs\android-studio\jbr'
.\gradlew.bat :androidApp:assembleDebug :androidApp:lintDebug
```

APK: `androidApp/build/outputs/apk/debug/androidApp-debug.apk`

초기 검증: Android APK 빌드, Android Lint(오류 0건), API 36 에뮬레이터 설치·시작 화면 표시 및 시작 직후 크래시 로그 확인을 완료했습니다. Gradle/AGP 업데이트 안내 경고는 호환 버전 고정 때문에 남을 수 있습니다.

이 빌드는 개발용 디버그 서명을 사용합니다. 스토어 배포용 서명과 결제 계정은 별도로 구성해야 합니다.

## Mac에서 iOS 개발 시작

1. 같은 저장소를 Mac에 가져옵니다. Windows의 `local.properties`, 빌드 결과, 캐시는 복사하지 않습니다.
2. Kotlin 버전과 호환되는 Xcode와 iOS Simulator, JDK 25를 설치하고 Xcode의 최초 실행 설정을 완료합니다. Kotlin 2.4.21의 공식 호환 표는 Xcode 26.4 기준이며, 향후 Mac 설정 시 다시 확인합니다.
3. 저장소 루트에서 `chmod +x gradlew`를 실행합니다.
4. `iosApp/iosApp.xcodeproj`를 Xcode로 열고 `iosApp` scheme과 iPhone 시뮬레이터를 선택합니다.
5. Run을 누르면 Xcode의 Compile Kotlin 단계가 `:composeApp:embedAndSignAppleFrameworkForXcode`를 실행해 공유 프레임워크를 빌드·연결합니다. CocoaPods는 사용하지 않습니다.

실제 iPhone에서 실행하려면 개인 Apple 계정을 Xcode에 등록하고 `iosApp/Configuration/Local.xcconfig`를 다음과 같이 만듭니다. 이 파일은 Git에서 제외됩니다.

```text
TEAM_ID = 개인_Apple_개발자_Team_ID
```

현재 앱 식별자는 양쪽 모두 `com.wcwdfu.cannect`입니다. 스토어에서의 사용 가능 여부는 등록 전에 확인합니다. Windows에서는 iOS 프레임워크와 앱을 빌드·실행할 수 없으며, 실제 iOS 동작은 Mac에서 검증해야 합니다. 최신 Compose의 지원 범위에 맞춰 Intel Mac 시뮬레이터 타깃은 포함하지 않았습니다.

## Git 계정

이 프로젝트는 **개인 GitHub 계정 `Wcwdfu` 전용**입니다. RIDE 회사 계정 및 회사 조직을 사용하지 않습니다.

현재 PC에는 저장소 로컬 작성자 `Wcwdfu <skb9731@gmail.com>`와 GitHub credential 사용자명을 설정했습니다. 전역 설정은 변경하지 않았습니다. 로컬 `.git/config`는 다른 PC로 복제되지 않으므로 새 PC에서도 아래 설정을 적용하고 원격 작업 전에 `gh auth status`를 확인합니다.

```shell
git config --local user.name Wcwdfu
git config --local user.email skb9731@gmail.com
git config --local user.useConfigOnly true
git config --local credential.https://github.com.username Wcwdfu
git config --local credential.https://github.com.useHttpPath true
```

원격 저장소는 [catchNextMoving/multiplatform-app](https://github.com/catchNextMoving/multiplatform-app)이며 비공개로 관리합니다. 조직 소유 저장소에 개인 `Wcwdfu` 계정으로 접근합니다.

## 참고 및 라이선스

- [Kotlin Multiplatform 호환성](https://kotlinlang.org/docs/multiplatform/multiplatform-compatibility-guide.html)
- [Android KMP 라이브러리 플러그인](https://developer.android.com/kotlin/multiplatform/plugin)
- [Android Studio 공식 다운로드](https://developer.android.com/studio)
- Xcode 프로젝트·기본 iOS 리소스는 [JetBrains 공식 템플릿](https://github.com/JetBrains/compose-multiplatform-template)을 바탕으로 모듈 연결, 앱 식별자, iOS 최소 버전 및 서명 설정을 수정했습니다. 원본 라이선스는 `licenses/JetBrains-template-Apache-2.0.txt`에 보존했습니다. iOS 앱 아이콘은 템플릿 임시 아이콘이며 출시 전에 교체합니다.
