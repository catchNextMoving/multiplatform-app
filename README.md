# 캐넥트 · Cannect

Catch Next Trading의 Kotlin Multiplatform + Compose Multiplatform 모바일 앱입니다. Android 출시를 우선 준비하며 화면과 비즈니스 로직은 iOS와 공유합니다. **현재 개발·검증 단계이며 스토어 출시가 완료된 앱이 아닙니다.**

## 구현 범위

| 기능 | 앱 구현 |
| --- | --- |
| 차트 검색 | PNG/JPG 선택·미리보기, 비회원 제한 안내, 회원 검색·진행 상태, 검색 기록·이름 변경·삭제, 유사 패턴의 과거 차트로 이동 |
| 시장 | 서버 종목 목록·검색, 시간봉, 실제 OHLCV 캔들·거래량, 확대·이동·봉 선택, 과거 구간, 기기 내 즐겨찾기 |
| 매매일지 | 읽기 전용 Binance USD-M 연결, 동기화 상태, 거래 목록·상세·통계, 메모·중요 표시·숨김 |
| 커뮤니티 | 게시글·댓글, 작성·수정·삭제, 이미지 첨부, 반응·북마크, 신고·사용자 차단 |
| 계정·설정 | 외부 브라우저 OAuth + PKCE, 프로필, 로그아웃, Google 재확인 후 계정 삭제 접수·상태 확인, 한국어/영어, 다크/라이트 모드, 정책·지원 링크 |

시장 차트는 저장된 데이터이며 실시간 호가를 보장하지 않습니다. 검색 유사도는 투자 수익 확률이 아닙니다. 매매일지는 주문·출금·이체를 실행하지 않습니다. 즐겨찾기는 이 기기에만 저장됩니다.

앱 구현과 운영 서버의 배포 상태는 별개입니다. 회원 로그인에는 서버의 `/api/v1/auth/mobile/authorize`, `/api/v1/auth/mobile/exchange` 및 `com.wcwdfu.cannect://auth/callback` 허용 설정이 필요합니다. 매매일지·검색·커뮤니티도 대응 서버 계약과 권한 설정이 배포되어야 동작합니다. 앱은 내부 Analyze 서버나 운영 DB에 직접 접속하지 않습니다.

회원 탈퇴의 앱 화면·API 연동과 단위 테스트는 구현했습니다. Google 재확인 후 `DELETE /api/v1/auth/me`로 삭제를 접수하고, 발급된 receipt로 `/api/v1/auth/account-deletion/status`의 진행 상태를 확인합니다. **대응 백엔드의 운영 배포·활성화 및 실제 삭제 검증은 아직 수행하지 않았습니다.** 서버의 `app.auth.account-deletion.enabled`는 기본값이 `false`이므로 마이그레이션·권한 정책·OAuth 설정을 확인한 뒤 활성화해야 합니다. 고객지원 연결을 탈퇴 기능 완료로 간주하지 않습니다. 정책·지원 연락처와 데이터 보관 범위도 실제 운영 환경에서 확인해야 합니다.

## 구조와 환경

```text
androidApp/                         Android 실행부·Keystore·사진 선택·Manifest·서명 설정
composeApp/src/commonMain/           공통 UI·API·세션·기능별 로직
  kotlin/com/wcwdfu/cannect/core/     HTTP·쿠키·CSRF·PKCE 세션·플랫폼 인터페이스
  kotlin/com/wcwdfu/cannect/feature/  home/search/market/journal/community/account
composeApp/src/commonTest/           API·모델·보안·상태 계약 테스트
composeApp/src/androidMain/          Android 네트워크·이미지·뒤로가기 구현
composeApp/src/iosMain/              iOS 네트워크·이미지·Swift 브리지·앱 진입점
iosApp/                             SwiftUI·Keychain·PHPicker·OAuth URL 콜백
tools/                              로컬 fixture 서버·Android UI 확인 도구
.github/workflows/android.yml       Android 빌드·Lint·공통 테스트 CI
```

| 항목 | 저장소 설정 |
| --- | --- |
| Kotlin / Compose Multiplatform | 2.4.21 / 1.12.2 |
| Material 3 / AGP / Gradle | 1.9.0 / 9.3.1 / 9.5.0 |
| Java | JDK 25, JVM 바이트코드 17 |
| Android | 최소 API 24, compile/target API 37 |
| Android SDK 패키지 | `platforms;android-37.0`, `build-tools;36.0.0`, `platform-tools` |
| iOS | 최소 15.0, iPhone ARM64·Apple Silicon 시뮬레이터 |

버전의 기준은 `gradle/libs.versions.toml`과 Gradle wrapper입니다. `gradle/gradle-daemon-jvm.properties`는 JDK 25를 지정하며 wrapper 배포본에는 SHA-256 검증을 적용합니다.

기능 추가 후에는 해당 기능의 상태 소유권·API 계약·오류 처리·코드 중복을 함께 검수합니다. 네트워크 계약은 기능별 repository와 파서, 화면 생명주기는 Compose 화면, 인증 상태 변경은 `SessionManager`, 기기 암호화는 플랫폼 저장소가 담당하도록 유지합니다. 리팩터링은 별도 브랜치/worktree에서 진행하고 인증·중복 요청 방지·작성 내용 보존 같은 기존 동작을 회귀 검증합니다.

공통 JSON 접근자는 `core/JsonValues.kt`를 사용하되 기능별 null·기본값 의미는 해당 파서에 남깁니다. 화면의 쓰기 요청은 `core/ui/MutationState`가 중복 실행·취소·오류 상태를 관리하고, 결과 불확실성이나 임시 첨부 정리처럼 기능에 종속된 정책은 기능 안에서 처리합니다. 검색 대화의 조회·폴링·페이지네이션은 `SearchConversationState`, 매매일지 메모와 서버 저장 기준값은 `JournalMemoDraft`가 소유합니다. 언어·테마와 세션 만료 이벤트는 읽기 전용 flow로 노출합니다.

## Windows에서 실행

1. Android Studio에서 저장소 루트를 엽니다. `androidApp` 폴더만 열지 않습니다.
2. Gradle JDK에 JDK 25를 지정하고 위 Android SDK 패키지를 설치합니다.
3. Android Studio가 기기별 SDK 위치를 `local.properties`에 생성하도록 합니다. 이 파일은 커밋하지 않습니다.
4. Gradle Sync 후 `androidApp` 실행 구성에서 에뮬레이터 또는 USB 디버깅 기기를 선택합니다.

이 PC의 Android Studio는 `C:\Users\user\AppData\Local\Programs\android-studio`에 설치되어 있으며 개발 AVD 이름은 `medium_phone`입니다. 다른 PC에서는 자신의 경로와 AVD를 사용합니다.

```powershell
$env:JAVA_HOME = "$env:LOCALAPPDATA\Programs\android-studio\jbr"
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
.\gradlew.bat :androidApp:assembleDebug :androidApp:lintDebug :composeApp:testAndroidHostTest
```

APK는 `androidApp/build/outputs/apk/debug/androidApp-debug.apk`, 테스트 보고서는 `composeApp/build/reports/tests/`, Lint 보고서는 `androidApp/build/reports/`에 생성됩니다. 실제 테스트 결과와 에뮬레이터 확인 결과는 해당 실행의 보고서를 기준으로 판단합니다.

일반 debug와 release의 기본 API 주소는 `https://catchnexttrading.com`입니다. HTTPS 테스트 서버를 지정할 경우 `cannect.apiBaseUrl`은 경로·쿼리·인증 정보가 없는 origin이어야 하며, PowerShell에서는 `'-Pcannect.apiBaseUrl=https://테스트서버'`처럼 인수 전체를 작은따옴표로 묶습니다. Release 작업은 HTTP 주소를 사용하면 실패합니다. 로컬 UI 테스트에는 일반 앱의 주소를 바꾸는 대신 아래의 별도 `fixture` 앱을 사용합니다.

Android 네트워크는 읽기 요청의 끊어진 연결을 복구할 수 있지만 **전송된 쓰기 요청을 자동 재전송하지 않습니다**. POST·PUT·PATCH·DELETE 본문은 OkHttp의 one-shot 방식으로 전송해 연결 단절 및 `503 + Retry-After: 0` 응답에 따른 중복 전송을 막습니다. 아직 전송하지 않은 연결 시도의 복구는 허용합니다. 응답을 받지 못한 쓰기 작업은 서버 처리 여부가 불확실하므로 결과를 먼저 확인해야 합니다.

## 로컬 fixture로 UI 확인

fixture는 운영 계정·DB·AI 검색을 호출하지 않는 메모리 기반 개발 서버입니다. 실제 서버 통합 검증을 대체하지 않습니다. Python 3과 Android 에뮬레이터가 필요합니다. 테스트 앱은 **`Cannect QA`**, 패키지는 **`com.wcwdfu.cannect.fixture`**이며 일반 앱과 별도로 설치됩니다. API 주소는 `http://10.0.2.2:18080`으로 고정됩니다.

첫 번째 PowerShell에서 실행합니다. 종료는 `Ctrl+C`입니다.

```powershell
python .\tools\mobile_fixture_server.py --port 18080
```

두 번째 PowerShell에서 fixture 전용 앱을 빌드하고 설치합니다. 기기 식별자는 `adb devices`에서 확인합니다.

```powershell
$env:JAVA_HOME = "$env:LOCALAPPDATA\Programs\android-studio\jbr"
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
$env:CANNECT_TEST_SERIAL = 'emulator-5554'
$adb = "$env:ANDROID_HOME\platform-tools\adb.exe"
.\gradlew.bat :androidApp:assembleFixture
& $adb -s $env:CANNECT_TEST_SERIAL install -r .\androidApp\build\outputs\apk\fixture\androidApp-fixture.apk
& $adb -s $env:CANNECT_TEST_SERIAL shell am start -n com.wcwdfu.cannect.fixture/com.wcwdfu.cannect.MainActivity
python .\tools\android_ui.py texts
python .\tools\android_ui.py shot fixture-home
```

fixture는 PKCE/state 검증 후 발급한 `WEASEL_SESSION` 쿠키로 회원 API를 인증합니다. `authenticated:true` 플래그만으로 로그인할 수 없습니다. 앱에서 로그인을 시작하면 가상 OAuth 콜백을 `/__test__/callback`에서 읽어 앱으로 돌려보낼 수 있으며, 아래 스모크 스크립트가 이 과정을 처리합니다. 콜백은 실제 Google 계정이나 운영 인증 코드를 사용하지 않습니다.

```powershell
Invoke-RestMethod -Uri 'http://127.0.0.1:18080/__test__/state' -Method Post -ContentType 'application/json' -Body '{"reset":true}'
Invoke-RestMethod -Uri 'http://127.0.0.1:18080/__test__/state' -Method Post -ContentType 'application/json' -Body '{"error":false,"search":"SUCCEEDED"}'
```

`reset:true`는 가상 글·댓글·첨부·세션·삭제 접수를 모두 초기화합니다. `error:true`는 503 실패 화면을, `search:NEEDS_INPUT`은 검색 추가 정보 안내를 확인할 때 사용합니다. 삭제를 접수한 뒤 `deletionStatus:COMPLETED`로 완료 상태를 전환할 수 있습니다. 오류 상태에서도 `/__test__/state`로 복구할 수 있습니다. `texts`, `click`, `contains`, `back`, `scroll`, `shot`은 `tools/android_ui.py`의 보조 명령이며, 스크린샷은 `androidApp/build/ui-smoke/`에 저장합니다. fixture 앱의 설치·삭제는 일반 앱의 데이터에 영향을 주지 않습니다.

fixture 서버를 실행한 상태에서 재현 가능한 UI 스모크 흐름을 실행할 수 있습니다. 이 명령은 지정한 에뮬레이터의 **fixture 앱 데이터만 초기화**하므로 해당 앱의 테스트용 작성 내용은 사라집니다. APK의 패키지·주소와 fixture 연결을 확인한 뒤 테스트를 시작하며, 일반 `com.wcwdfu.cannect` 앱은 조작하지 않습니다.

```powershell
python .\tools\run_android_smoke.py --serial emulator-5554 --fixture-apk .\androidApp\build\outputs\apk\fixture\androidApp-fixture.apk
```

기본 흐름은 시장, 비회원 검색, 커뮤니티, 매매일지, 설정·실패 응답입니다. `--flows market,guest`, `--fixture-url http://127.0.0.1:18080`, `--output androidApp/build/ui-smoke/my-run`, `--adb 경로`, `--aapt 경로`로 범위를 조절할 수 있습니다. 필요한 경우 가상 OAuth 로그인을 먼저 진행합니다. 스크린샷, 민감값을 제거한 크래시 로그와 `summary.json`을 출력하며 실제 운영 인증 코드는 사용하지 않습니다.

## CI와 Release 준비

### 함께 준비한 서버·웹 변경

모바일 앱 저장소와 별도로 다음 변경을 독립 worktree에 커밋했습니다. **아래 서버·웹 커밋은 운영에 배포하지 않았으며, 앱 push가 서버·웹 배포를 의미하지 않습니다.**

| 저장소 | 준비된 브랜치·커밋 | 내용·검증 |
| --- | --- | --- |
| `backend/weasel` | `feature/account-deletion` · `a7786c7ae507c8f20199881fd83668037190f6ce` | 모바일 인증·PKCE, 커뮤니티 신고·차단, 비동기 계정 삭제를 통합. 테스트 277개 및 `bootJar` 통과 |
| `web-frontend` | `feature/mobile-release-web-support` · `1351367025fec7faf06cacd72f1b752f1a77990e` | 외부 `/account-deletion` 안내·요청 경로와 관리자 신고 처리 화면. 관련 테스트 22개·구조 검사 4개 및 build 통과 |

백엔드 통합 브랜치에는 `feature/mobile-session-auth`의 `e430ca6`과 `feature/community-moderation`의 `1cb5785`에 해당하는 변경이 이미 포함되어 있습니다. 중복 cherry-pick하지 않습니다. 각 worktree는 해당 저장소의 `build/worktrees/` 아래에 있습니다. 기존 작업 브랜치와 미커밋 변경은 유지했습니다.

백엔드의 `DOCS/ko/auth/front/MOBILE_AUTH_INTEGRATION_ko.md`와 `ACCOUNT_DELETION_ko.md`를 배포 계약으로 확인합니다. 기존 스키마 이력을 확인한 후 V54 신고·차단과 V55 계정 삭제 마이그레이션을 순서대로 적용해야 합니다. 원본 백엔드 작업 공간의 미커밋 `V53__add_trading_journal_read_aggregates.sql` 및 관련 마이그레이션 검증 작업은 보존했으며 모바일 지원 통합 브랜치에 포함하지 않았으므로, 배포 준비 시 해당 작업의 반영 여부와 스키마 순서도 함께 확인해야 합니다. 모바일 인증은 `APP_MOBILE_AUTH_ENABLED=true`, `APP_MOBILE_AUTH_ALLOWED_REDIRECT_URIS=com.wcwdfu.cannect://auth/callback` 설정이 필요하며, 삭제 접수는 `APP_ACCOUNT_DELETION_ENABLED=true`로 별도 활성화합니다. 기존 형식의 세션은 재로그인이 필요합니다.

유료 권리·결제·활성 billing key 또는 본인인증 CI 정책이 미정인 계정은 서버가 삭제를 거절하도록 구현되어 있습니다. 해당 운영 정책과 UGC 신고 처리 담당·절차는 출시 전에 확정해야 합니다. 앱은 접수·완료·결과 불확실 상태를 구분하며, 운영 계정이나 실제 결제 데이터로 삭제를 실행하지 않았습니다.

GitHub Actions는 Ubuntu에서 JDK 25·Android SDK를 설치하고 Gradle wrapper 검증, 일반 앱의 `assembleDebug`, `lintDebug`, `testAndroidHostTest`를 수행합니다. 보고서와 debug APK를 artifact로 보관합니다. PR과 `main`, `develop`, `feature/**`, `fix/**`, `refactor/**`, `chore/**` push에서 동작하며 저장소 권한은 읽기만 부여합니다. 원격 CI에는 fixture 에뮬레이터 테스트가 포함되지 않으며, 스토어 배포나 서명키 생성도 수행하지 않습니다.

아래 환경 변수를 **모두 생략하면 unsigned release bundle**을 만들 수 있습니다. 일부만 설정하면 잘못된 서명을 방지하기 위해 설정 오류로 중단합니다.

| 환경 변수 | 값 |
| --- | --- |
| `CANNECT_KEYSTORE_PATH` | 기존 개인 프로젝트 업로드 키 파일의 절대 경로 |
| `CANNECT_KEYSTORE_PASSWORD` | 키 저장소 비밀번호 |
| `CANNECT_KEY_ALIAS` | 서명 키 alias |
| `CANNECT_KEY_PASSWORD` | 해당 키 비밀번호 |

```powershell
.\gradlew.bat :androidApp:bundleRelease
```

출력은 `androidApp/build/outputs/bundle/release/androidApp-release.aab`입니다. Release에는 R8 코드·리소스 축소가 적용됩니다. 서명 없는 AAB는 Play 배포용이 아니며 위 명령이 성공했다고 스토어 출시가 완료되는 것은 아닙니다. 서명키·비밀번호를 Gradle 파일이나 저장소에 넣지 않습니다. `.jks`, `.keystore`, `keystore.properties`는 Git 제외 대상입니다.

Android 출시 전 남은 항목:

- 개인 Play Console 계정, 앱 식별자 소유권과 업로드 키·Play App Signing 설정
- 운영 서버의 모바일 로그인·회원 탈퇴 배포 및 실제 계정으로 왕복 검증
- 실제 Binance 읽기 전용 연결과 검색·게시글 권한, 오류·재로그인 흐름 검증
- release AAB의 축소 코드·실제 기기 검증, 내부 테스트 트랙 테스트
- 개인정보처리방침·계정 삭제 안내, 데이터 보안 설문, 콘텐츠 등급·UGC 운영 정책
- 앱 소개·스크린샷·지원 연락처·버전 정보 등 스토어 등록 자료

## Mac에서 iOS 이어서 개발

iOS 플랫폼 어댑터와 Swift 실행부는 구현했지만 **Windows에서 iOS 빌드·실행을 검증하지 않았습니다.** Keychain, PHPicker, Safari OAuth 콜백과 공유 기능은 Mac/Xcode에서 확인해야 합니다.

1. 저장소를 Mac에 가져옵니다. Windows의 `local.properties`, 캐시와 빌드 결과는 복사하지 않습니다.
2. 프로젝트 Kotlin 버전에 호환되는 Xcode와 JDK 25를 설치합니다. Xcode 버전은 [공식 호환 표](https://kotlinlang.org/docs/multiplatform/multiplatform-compatibility-guide.html)에서 다시 확인합니다.
3. 루트에서 `chmod +x gradlew`를 실행합니다.
4. `iosApp/iosApp.xcodeproj`를 열고 `iosApp` scheme 및 iPhone 시뮬레이터를 선택합니다.
5. Xcode의 Compile Kotlin 단계가 `:composeApp:embedAndSignAppleFrameworkForXcode`로 공통 프레임워크를 연결합니다.

실제 iPhone 서명은 개인 Apple 계정으로 설정하고 Git에서 제외된 `iosApp/Configuration/Local.xcconfig`에 `TEAM_ID = 개인_Team_ID`를 둡니다. Swift/Kotlin 브리지 컴파일, URL 콜백의 cold/warm launch, Keychain 유지·로그아웃, 이미지 선택·취소·용량 제한과 iPad 공유창을 검증해야 합니다. iOS 아이콘은 아직 템플릿 임시 아이콘입니다.

## 개발 브랜치 운영

기본 브랜치와 개발 통합 기준은 **`develop`**입니다. 기능·수정·리팩터링은 `develop`에서 분기하여 작업하고, 검수와 관련 검증 후 `develop` 대상으로 PR을 열어 스쿼시 통합합니다. 응집도가 다른 병렬 작업은 별도 worktree를 사용합니다.

**`main`은 배포용 브랜치**이며 현재 배포 계획은 없습니다. 배포 승격 요청 시점에만 검증된 `develop` 변경을 반영합니다. GitHub Actions는 빌드·테스트만 수행하며 앱을 스토어에 제출하지 않습니다. 세부 작업 규칙은 [AGENTS.md](AGENTS.md)에 기록합니다.

## 개인 Git 계정

승인된 저장소는 [catchNextMoving/multiplatform-app](https://github.com/catchNextMoving/multiplatform-app)입니다. 인증과 커밋 작성에는 **개인 `Wcwdfu` 계정만** 사용하고 RIDE 회사 계정이나 조직을 사용하지 않습니다. 새 PC에서는 저장소 로컬 설정을 적용하고 원격 작업 전에 `gh auth status`, `git remote -v`, `git config --local user.name`, `git config --local user.email`을 확인합니다.

```shell
git config --local user.name Wcwdfu
git config --local user.email skb9731@gmail.com
git config --local user.useConfigOnly true
git config --local credential.https://github.com.username Wcwdfu
git config --local credential.https://github.com.useHttpPath true
```

Xcode 프로젝트의 기반은 [JetBrains Compose Multiplatform 템플릿](https://github.com/JetBrains/compose-multiplatform-template)이며 원본 라이선스는 `licenses/JetBrains-template-Apache-2.0.txt`에 보존합니다.
