# 아리아 내비게이션 (ARIA NAV) — Android 1.2.0

삼성 갤럭시 탭 S6 Lite(**SM-P610, RAM 4GB, 1280×800 가로**)에서 실제 설치·실행할 수 있도록 다시 만든 한국형 안드로이드 내비게이션 앱입니다. 기존 `AriaNav_Android_Project.zip`의 빈 보라색 지도 문제를 없애고, 검색·실제 도로 경로·턴바이턴·모의주행·실제 GPS 주행·아리아 음성 명령·오프라인 지도까지 하나의 앱으로 연결했습니다. **1.1.0**에서는 사용자가 설정에 직접 입력한 API 키로 동작하는 **아리아 AI(LLM API) 하이브리드 모드**와 **시작 크래시 방어/리포터·안전 모드**를 추가했고, **1.1.1**에서는 SM-P610에서 보고된 `MapView` 레이아웃 인플레이션 크래시(`MapLibreConfigurationException`)를 근본 수정했고, **1.1.2**에서는 그 직후 발생한 검색 결과 어댑터의 `setHasStableIds` 호출 순서 크래시(`IllegalStateException`)를 수정했습니다. **1.2.0**에서는 참고 사진(기아 Gen5W 감성의 다크 3D 내비게이션 HUD)을 기준으로 주행 화면 전체를 다크 반투명 HUD로 재디자인하고, 한국형 **내비게이션 전용 지도 스타일**·발광 블루 경로선·한글 지명 우선·과속 단속 카메라/어린이 보호구역 경고(한국어 TTS)·OSM 제한속도 표시·설정 화면 크래시 수정을 넣었습니다.

- 패키지명: `com.example.arianav` (기존 설치본과 호환되는 패키지명 유지)
- 버전: `versionCode 6`, `versionName 1.2.0`
- SDK: `minSdk 26`, `targetSdk 35`, `compileSdk 35`
- 툴체인: JDK 17, Kotlin 2.0.21, Gradle 8.9, AGP 8.7.3
- UI: Compose 대신 **ViewBinding + XML** (4GB RAM 태블릿에서 메모리·초기화 부담 최소화)
- 지도: **MapLibre GL Android 11.8.0**

> **저장소 반영 참고** — GitHub App에 `workflows` 쓰기 권한이 없어 루트 `.github/workflows/build-apk.yml` 교체는 `refusing to allow a GitHub App to create or update workflow ... without workflows permission` 오류로 거부됐습니다. 대신 원격 저장소의 기존 워크플로가 `android/`를 빌드하므로, 최신 소스를 `android/`에도 동일하게 미러링해 **Actions 빌드 성공과 `AriaNav-debug-apk` Artifact 생성까지 확인**했습니다. `android-project/`가 원본이고, 개선된 워크플로 파일은 `android-project/.github/workflows/build-apk.yml`과 이 zip 안에 들어 있습니다. `workflows` 권한이 부여되면 루트 워크플로만 이 파일로 교체하면 됩니다.

## 0. v1.2.0 업데이트 — 다크 3D 내비 HUD · 내비 전용 지도 · 안전 알림

### 0-1. 주행 화면 (참고 사진 / Gen5W 스타일 다크 HUD)
- **기본 지도 테마**: 어두운 슬레이트/네이비 배경(`#0F1623`), 입체 3D 건물(`fill-extrusion` `#2E3A4C`), 어두운 그린 공원(`#1F3A30`), 짙은 블루 하천(`#15324D`), 짙은 아스팔트 도로(`#1D2532` + 밝은 외곽선)의 **다크 3D 내비 지도**를 주행 기본값으로 적용했습니다. 설정의 **주간 밝은 지도 테마**(기본 꺼짐)를 켜면 Liberty 기반 밝은 내비 스타일로 전환됩니다.
- **발광 일렉트릭 블루 경로선**: 넓은 반투명 블루 글로우(`#1A73FF`, `line-blur`, opacity 0.35) → 진한 블루 바디(`#007BFF`) → 밝은 시안 코어(`#58C4FF`) 3겹 레이어, 줌 레벨별 두께 `interpolate`. 대안 경로는 슬레이트 그레이(`#8B98A9`) + 얇은 흰 외곽선.
- **상단 슬림 다크 상태 바**(주행 중): `[홈]` | `ARIA NAV` | 실시간 시계(`오후 8:45`) | GPS/모의주행 상태.
- **좌측 3단 다크 반투명 HUD 카드**(`#D8111824`, `#3B4A63` 1dp 테두리, 14dp 라운드, 흰색 고대비 텍스트):
  1. 회전 안내 카드 — 큰 흰색 회전 아이콘, 굵은 남은 거리(`1.2 km`), 안내 문구, 얇은 구분선, **다음 회전 미리보기**(`300 m 좌회전 · 도로명`).
  2. 도착 예정 카드 — 목적지명/실제 GPS 배지, 깃발 아이콘 + `도착 예정 / 오후 8:53` | 구분선 | `8분 / 3.8 km`, 진행률 슬림 프로그레스 바. 모의주행 중에는 같은 카드 안에 **일시정지/재개 + `1x / 2x / 5x / 10x` 배속 칩**을 한 줄로 표시합니다.
  3. 속도계 카드 — **한국형 빨간 원 제한속도 표지**(흰 바탕 + 빨간 테두리 + 검은 숫자) + 큰 현재 속도(`53 km/h`). 제한속도는 **OSM `maxspeed`를 실제로 찾은 경우에만** 표시하고, 없으면 `--`를 표시합니다(임의 숫자 금지).
- **지도 하단 중앙 위치 알약**: 현재 지역명(`경기도 화성시 기산동` 등, Photon 역지오코딩)을 반투명 다크 알약으로 표시합니다.
- **우측 다크 반투명 세로 컨트롤**: `2D/3D` 토글, 빨간 북쪽 바늘이 있는 원형 나침반(`N`), `+ / −` 통합 라운드 카드, 내 위치 버튼, 그리고 파랑→인디고 그라데이션의 **아리아 음성 버튼**(흰 마이크 아이콘 + `아리아` 라벨).
- **하단 풀와이드 다크 도크 바**: `메뉴 | 검색 | 즐겨찾기 | 최근목적지 | 설정 | 종료`. 모두 선명한 흰색 아이콘·흰색 글씨이며, `종료`는 코랄 레드(`#E53935`) + 흰 글씨로 강조했습니다. 안내 중이 아닐 때는 기존 상단 검색창·빠른 칩과 유사한 흐름으로 동작하며, 도크의 검색/즐겨찾기/최근목적지는 현재 안내를 종료할지 확인한 뒤 엽니다.
- **현재 위치 마커**: 반투명 파란 오차 원 + 흰 테두리 + 파란 원 + 흰색 전방 셰브론. 주행 중에는 진행 방향(bearing)에 맞춰 회전합니다. 출발지는 에메랄드 원형 핀, 목적지는 코랄/레드 핀입니다.

### 0-2. 내비게이션 전용 지도 스타일 (`MapStyleStyler.kt`)
- 스타일 로드 직후 OpenFreeMap Liberty(주간)와 CARTO Dark Matter(야간/다크)의 실제 레이어 ID를 확인해(각 스타일 JSON 111개·95개 레이어) 배경·녹지·수계·건물·도로 위계·라벨 색상을 다시 칠합니다. 모든 레이어 호출은 개별 `try/catch(Throwable)`로 감싸 어떤 레이어가 없거나 이름이 달라도 크래시하지 않습니다.
- **한글 지명 우선(`applyKoreanLabels`)**: `text-field`가 지명을 표시하는 symbol 레이어에 `coalesce(get("name:ko"), get("name:ko-Latn"), get("name"))`을 적용합니다(도로 번호 방패 레이어는 제외).
- **라벨 정리**: 자잘한 POI 라벨(`poi_r1/r7/r20`, `poi_stadium`, `poi_park` 등)은 줌 17 이상에서만, 대중교통 POI는 16 이상에서만 표시해 도로·경로·주요 지명이 묻히지 않게 했습니다.
- **주간 밝은 테마**(설정 → 주간 밝은 지도 테마 ON): 고속도로 오렌지(`#F59E0B`) + 진한 외곽선, 간선 골드(`#FFE082`), 보조 화이트 + 연회색 외곽선, 이면도로 연회색. **다크 테마**(기본): 사진과 같은 어두운 아스팔트 + 밝은 외곽선.
- **3D 주행 카메라**: 주행/3D 모드에서 `tilt(52.0)` + 진행 방향 `bearing` + 아래쪽 여백을 주는 `setPadding(6, 150, 6, 230)`으로 전방 도로를 넓게 보여 줍니다.

### 0-3. 검색 → 경로 → 주행 실동작 점검·보강
- **검색(`SearchRepository`)**: 모든 요청에 `User-Agent: AriaNav/1.2 (Android)`, 검색 타임아웃 connect/read 10초. Photon 결과가 0건이거나 오류면 자동으로 Nominatim 한국 주소 검색으로 폴백하고, 둘 다 실패하면 **내장 주요 거점 + 즐겨찾기 + 최근 검색(초성 포함)**으로 즉시 보여주며 오류 원인을 상태 문구에 표시합니다. 내장 거점에 서울시청·기흥동탄IC·기흥IC·동탄역·화성시청·화성시 기산동을 추가했습니다.
- **경로(`RouteRepository`)**: 출발지 우선순위 **최근/실제 GPS → 현재 지도 중심 → 기본 위치(서울시청 37.5665, 126.9780)**. 어떤 출발지인지 미리보기 카드(`출발: …`)와 토스트로 알립니다. GPS 이력이 없을 때 지도 첫 화면도 서울시청 zoom 12로 시작합니다. OSRM `router.project-osrm.org` 실패 시 FOSSGIS 공개 OSRM(`routing.openstreetmap.de/routed-car`)으로 자동 폴백합니다.
- **경로 비교 카드**: `추천` / `대안 1` / `대안 2` 카드에 소요시간·거리·경유 도로명 요약을 표시하고, 탭하면 지도 강조가 즉시 바뀝니다. `안내 시작`(로열 블루 `#1D6FFF`)과 `모의주행`(에메랄드 `#116B43`) 버튼은 항상 선명한 색으로 활성 상태이며, 경로가 없으면 토스트로 이유를 안내합니다(회색 비활성 버튼 없음).
- **실제주행**: 위치 권한이 없으면 `설정 열기 / 모의주행 전환 / 닫기` 다이얼로그, GPS가 꺼져 있으면 `설정 열기 / 모의주행 전환 / 닫기` 다이얼로그를 보여 크래시 없이 안내합니다. 도착 판정(남은 거리 35m 미만)과 실제 위치 주행 진행률을 추가했습니다.

### 0-4. 과속 단속 카메라 · 어린이 보호구역 알림 (OSM 공개 데이터)
- 경로 bbox의 Overpass API에서 `node["highway"="speed_camera"]`, `node/way["amenity"="school"]`, `["school"="yes"]`, `way["zone:school"="yes"]`를 조회합니다. 응답 실패 시 여러 공개 Overpass 미러를 순차 시도합니다.
- 지도에 **과속 단속 카메라(레드 원형)**, **어린이 보호구역/학교(앰버 원형)** 마커를 표시합니다.
- 주행 중(모의/실제) 전방 **약 450m** 안에 들어오면 상단 경고 배지(`과속 단속 주의 · 전방 320 m` / `어린이 보호구역 주의 · …`)를 띄우고, **한국어 TTS로 1회 안내**합니다: `"전방 300미터 앞 과속 단속 주의 구간입니다."`, `"전방 300미터 어린이 보호구역입니다. 서행하세요."`. 같은 지점은 60초 쿨다운과 세션 내 1회로 반복을 막습니다. 설정의 **음성 안내**와 **과속 단속·어린이 보호구역 알림** 토글에 연동됩니다.
- 설정과 앱 안내에 **“공개 지도(OpenStreetMap) 기준 참고용이며 실제 단속 카메라·어린이 보호구역과 다를 수 있습니다. 실시간 단속 정보가 아닙니다.”**를 명시했습니다. 제한속도 표지도 OSM `maxspeed`가 없으면 `--`로 표시합니다.

### 0-5. 설정 화면 크래시 수정 · 버튼 색상 점검
- **설정 크래시**: `activity_settings.xml`의 Material3 전용 `MaterialSwitch` 6개를 AppCompat `SwitchCompat`으로 교체했습니다(MaterialComponents 테마에서 인플레이션 실패 가능). `SettingsActivity.onCreate()`는 (1) 레이아웃 인플레이션 (2) 저장소/LLM 클라이언트 (3) 창 설정 (4) 스피너 (5) 값 표시 (6) 리스너 (7) 각 목록/상태 순으로 **단계별 `try/catch(Throwable)`**로 격리해 어느 단계가 실패해도 앱이 종료되지 않고 `AriaApplication.recordStartupError`로 `last_crash.txt`에 기록 후 토스트로 알립니다. 메인 화면의 설정 버튼 클릭도 `try/catch`로 감쌌습니다.
- **버튼 색상**: `안내 시작` 로열 블루 `#1D6FFF`, `모의주행` 에메랄드 `#116B43`, `종료` 코랄 레드 `#E53935`, `아리아` 블루→인디고 그라데이션, 우측 지도 컨트롤은 다크 반투명 + 흰 아이콘으로 고대비를 유지했습니다. MaterialButton `isEnabled=false`로 회색이 되는 경로를 없앴고, 경로 계산 전에 눌러도 이유를 토스트로 안내합니다.
- **설정 토글 추가**: `내비게이션 전용 지도 스타일`(기본 켜짐), `과속 단속·어린이 보호구역 알림`(기본 켜짐). 기존 `야간 지도 스타일` 스위치는 `주간 밝은 지도 테마`(기본 꺼짐 = 다크 3D 내비 지도)로 의미를 바꿨습니다.

## 1. 기존 프로젝트에서 고친 점

| 문제 | 수정 내용 |
|---|---|
| 서울 확대 시 도로·지명 없이 단색 배경만 나옴 | 저줌 세계 윤곽선 전용 `demotiles.maplibre.org`를 제거하고 OpenFreeMap **Liberty** 벡터 스타일 적용. 야간은 HTTP 200을 확인한 CARTO **Dark Matter** 사용 |
| 지도 오류·로딩 상태 없음 | 상단 로딩 배너, `MapView.addOnDidFailLoadingMapListener` 기반 오류 배너 + **재시도** 버튼, `ACCESS_NETWORK_STATE` 권한 추가 |
| 빌드 워크플로가 Gradle 파일을 `cat >>`로 덧붙임 | `.github/workflows/build-apk.yml`이 `android-project/`를 그대로 빌드. Gradle 파일 변조 없음 |
| `MainActivity.kt` 192줄 단일 파일 | `data / util / nav / voice / service / offline / ui` 모듈로 분리, 주요 기능 전부 구현 |
| 모의주행이 서울시청 좌표에 고정 | 실제 OSRM 경로 좌표를 거리 보간으로 이동. 출발지는 GPS/지도 중심에서 결정되며 고정 데모 좌표 없음 |

## 2. 구현된 기능

1. **메인 지도 화면** — 풀블리드 MapLibre 지도, 탈출 없이 로딩/오류 배너, 출발·현재 위치·목적지 마커, 실제 도로 경로선과 대안 경로선, 2D/3D(50°) 전환, 나침반, 북쪽 고정, 확대/축소, 내 위치, 설정, 아리아 버튼. 검색 바·빠른 칩(집/회사/즐겨찾기/최근/주유소/주차장/음식점/카페/편의점)과 가로·세로 화면 회전 대응.
2. **경로 미리보기·대안 경로** — OSRM 실제 도로 경로 최대 3개, 예상 시간·거리·첫 안내 표시, 대안 선택 시 파란색 강조와 지도 재맞춤.
3. **목적지 검색** — Photon 전국 자동완성(한국 bbox, 현재 위치 편향), Nominatim 주소 보조, 280ms 디바운스, 초성 검색(`ㄱㄴㅇ` → 강남역 등)은 로컬 즐겨찾기·최근·주요 거점에 적용. 결과 별 버튼으로 즐겨찾기 추가/해제.
4. **주변 장소** — Overpass API로 현재 위치(없으면 지도 중심) 반경 4km의 주유소·주차장·음식점·카페·편의점을 실제 조회하고 직선거리순 정렬. 실패 시 Photon 검색으로 대체.
5. **주행 HUD** — 상단 회전 안내 카드(방향 아이콘·남은 거리·도로명·주행 모드), 하단 속도(km/h)·남은 거리·남은 시간·ETA·종료 버튼, 모의주행 일시정지/재개·배속(1x/2x/5x/10x).
6. **모의주행** — `SimulationEngine`이 실제 경로 폴리라인을 따라 100ms 간격으로 보간 이동. 카메라 추적, 500m/200m/도착 음성 안내, 속도·남은 시간·ETA 갱신.
7. **실제 GPS 주행** — `NavigationForegroundService` (`foregroundServiceType="location"`), FusedLocation 1초 업데이트, 알림/종료 액션. 폴리라인에서 60m 이상 벗어나면 15초 쿨다운으로 자동 재탐색하고 새 경로를 안내.
8. **아리아 음성 비서** — 버튼 호출(`SpeechRecognizer`, `ko-KR`)로 집/회사 안내, 가까운 주유소·주차장·음식점·카페·편의점, “목적지 X 설정해줘/…로 안내”, 경로 안내 시작·종료, 확대·축소, 3D/2D, 모의주행 시작·종료, 현재 위치를 처리. `AriaWakeService`는 “아리아” 호출어 상시 듣기 포그라운드 마이크 서비스이며, 기기 제한 시에도 버튼 호출은 항상 동작합니다.
8-1. **아리아 AI (LLM API, 1.1.0 신규)** — 설정에서 **OpenAI**(`gpt-4o-mini`), **Google Gemini**(`gemini-2.0-flash`, OpenAI 호환 엔드포인트), **직접 입력(OpenAI 호환: Groq/OpenRouter/Together/Ollama 등)** 중 선택. 명확한 13종 단축 명령은 기기 내부에서 무료·즉시 실행하고, 규칙에 없는 자연어 질문·복합 요청만 `AriaLlmClient`(HttpURLConnection, 타임아웃 15초)로 보내 `{"reply","action","query"}` JSON을 받아 reply를 카드+한국어 TTS로 읽고 실제 앱 동작(검색·길찾기·주변·확대/축소·3D/2D·모의주행·집/회사·현재 위치·안내 종료)을 실행합니다. JSON이 아니면 일반 텍스트를 그대로 읽고, HTTP 401/403/404/429/5xx·네트워크 오류는 한국어로 안내하며 실패 시 로컬 규칙으로 폴백합니다. 설정의 **연결 테스트**는 실제 짧은 요청으로 성공/실패와 응답 시간을 표시합니다.
   - **보안**: API 키는 소스·리소스·BuildConfig·gradle.properties에 넣지 않았습니다. 설정 화면에서 사용자가 입력한 키만 기기 내부에서 **Android Keystore AES-256-GCM**으로 암호화해 저장(`data/ApiKeyCipher.kt`)하며, `allowBackup="false"`·백업 제외 규칙으로 백업/기기 이전에서 빠지고, 로그·화면에 키를 표시하지 않습니다. 엔드포인트는 HTTPS만 허용(localhost만 HTTP). 자세한 내용은 `API_AND_OFFLINE.md` 5장.
8-2. **시작 크래시 방어·리포터·안전 모드 (1.1.0 신규)** — v1.0.0이 SM-P610에서 “켜자마자 꺼짐”으로 보고된 건을 받아 시작 경로를 감사했습니다. `AriaApplication`이 전역 `UncaughtExceptionHandler`로 스택을 `filesDir/last_crash.txt`·`getExternalFilesDir(null)/last_crash.txt`에 저장하고 다음 실행 때 다이얼로그(복사 가능)로 보여 줍니다. `MapLibre.getInstance()`·`MapView` 콜백·라이프사이클, TTS, SpeechRecognizer, 설정/오프라인 화면 초기화를 각각 `Throwable`로 감싸 한 기능이 실패해도 앱이 계속 열리며, 이전 시작이 지도 초기화 전에 끊기면 다음 실행은 **자동 안전 모드**(지도 엔진 건너뜀, 배너의 “정상 모드로 다시 시작” 버튼으로 재시도)로 엽니다. 레이아웃 인플레이션 실패 시에는 비상 화면을 표시합니다. 자세한 원인 추정과 조치는 `API_AND_OFFLINE.md` 6장.
8-3. **`MapView` 인플레이션 크래시 수정 (1.1.1 신규)** — v1.1.0이 SM-P610에서 `android.view.InflateException: Binary XML file line #12 in com.example.arianav:layout/activity_main` → `MapLibreConfigurationException: Using MapView requires calling MapLibre.getInstance(...) before inflating or creating the view`로 즉시 종료된 실제 스택트레이스를 받아 수정했습니다. `activity_main.xml`에서 `org.maplibre.android.maps.MapView`를 제거하고 빈 `FrameLayout(@id/mapContainer)`로 교체해 ViewBinding 인플레이션은 MapLibre를 전혀 건드리지 않습니다. 정상 모드에서만 `MainActivity.setupMap()`이 `MapLibre.getInstance(applicationContext, null, WellKnownTileServer.MapLibre)`(11.8.0 실제 3인자 시그니처, 중복 호출 안전)을 `try/catch(Throwable)` 안에서 성공시킨 뒤 `MapView(this)`를 코드로 생성해 `mapContainer`에 부착하고 `mv.onCreate(savedInstanceState)`를 호출합니다. `MainActivity`의 `mapView`는 nullable이며 `onStart/onResume/onPause/onStop/onLowMemory/onDestroy/onSaveInstanceState`는 모두 `mapView?.`로 안전 호출합니다. 안전 모드에서는 지도 엔진을 아예 초기화하지 않습니다. 다른 레이아웃(`activity_offline_map.xml`·`activity_settings.xml`)에는 `MapView`가 없음을 확인했고 `OfflineMapActivity`도 동일한 3인자 초기화를 사용합니다. 자세한 내용은 `API_AND_OFFLINE.md` 6-1장.
8-4. **검색 결과 RecyclerView 크래시 수정 (1.1.2 신규)** — v1.1.1이 SM-P610에서 `MapView` 초기화를 통과한 직후 `MainActivity.setupSearch()`(926줄)에서 `java.lang.IllegalStateException: Cannot change whether this adapter has stable IDs while the adapter has registered observers.`로 종료된 실제 스택트레이스를 받아 수정했습니다. 원인은 `b.searchResults.adapter = searchAdapter`로 RecyclerView에 어댑터를 붙여 옵저버가 등록된 **뒤에** `searchAdapter.setHasStableIds(false)`를 호출한 순서 버그입니다. `setHasStableIds(false)`를 `adapter` 지정 **이전**으로 옮겼습니다. 전체 소스에서 `setHasStableIds` 호출은 이 1곳뿐임을 grep으로 확인했고, `OfflineMapActivity`·`SettingsActivity`의 어댑터 연결에는 같은 패턴이 없습니다. 자세한 내용은 `API_AND_OFFLINE.md` 6-2장.
9. **음성 안내** — `GuidanceSpeaker`가 한국어 TTS로 500m/200m/도착/재탐색/출발을 안내. 설정 볼륨(0~100%) 적용, 일반 2.2초·동일 안내 8초·단계별 쿨다운으로 반복 방지.
10. **오프라인 지도** — MapLibre `OfflineManager`로 9개 권역(서울, 경기 남부·화성·수원, 경기 북부, 인천, 부산, 대전, 대구, 광주, 제주)을 바운딩 박스·줌 범위로 다운로드. 진행률·저장 용량·완료 상태 표시, 일시정지/계속, 삭제 지원. **오프라인 경로 탐색은 미구현**임을 화면과 문서에 명시.
11. **설정 화면** — 음성 안내 ON/OFF, 볼륨, 아리아 상시 듣기(권한·배터리 안내), 기본 3D, 야간 지도, 기본 확대, **아리아 AI (LLM API) 설정**(사용 토글·제공자 스피너·엔드포인트 URL·모델명·API 키 마스킹 입력·저장·연결 테스트·키 삭제·실패 시 로컬 폴백·요금/보안 안내), 오프라인 지도 관리, 즐겨찾기 삭제, 최근 검색 삭제(최대 30건), 위치/마이크/알림 권한 상태, 앱 정보.
12. **홈/회사 설정** — 검색 결과의 별을 누르면 즐겨찾기. 지도 화면의 **집/회사 칩을 길게 누르면** 등록 장소를 지우고 새 검색 결과를 저장할 수 있습니다. 처음 등록도 집/회사 칩을 눌러 검색 결과를 선택하면 됩니다.

## 3. 프로젝트 구조

```
android-project/
├─ .github/workflows/build-apk.yml   # GitHub Actions (직접 빌드 + Artifact)
├─ build.gradle.kts / settings.gradle.kts / gradle.properties
├─ gradlew / gradle/wrapper/         # Gradle 8.9 Wrapper
└─ app/
   ├─ build.gradle.kts
   └─ src/main/
      ├─ AndroidManifest.xml
      ├─ java/com/example/arianav/
      │  ├─ AriaApplication.kt        # 크래시 리포터·자동 안전 모드
      │  ├─ MainActivity.kt
      │  ├─ data/ (Models, AppPreferences, ApiKeyCipher, SearchRepository, RouteRepository)
      │  ├─ util/ (ChosungMatcher, GeoMath, ManeuverFormatter)
      │  ├─ nav/SimulationEngine.kt
      │  ├─ voice/ (AriaCommandParser, AriaAssistant, AriaLlmClient, GuidanceSpeaker)
      │  ├─ service/ (NavigationForegroundService, AriaWakeService, NavigationBus)
      │  ├─ offline/OfflineMapManager.kt
      │  └─ ui/ (SettingsActivity, OfflineMapActivity, SearchAdapter, OfflineRegionAdapter)
      └─ res/ (XML 레이아웃, 벡터 아이콘, 다크/라이트 색상, xml/network_security_config·backup_rules·data_extraction_rules)
```

## 4. 빌드 검증 결과

- **실제 로컬 빌드 성공 (1.2.0)**: JDK 17 + Android SDK 35 + Gradle 8.9 Wrapper로 `./gradlew assembleDebug` → `BUILD SUCCESSFUL` (이 환경의 JVM 메모리 제약으로 `-Dorg.gradle.jvmargs="-Xmx1536m -Dfile.encoding=UTF-8"` 사용)
- **실제 APK 산출**: `app/build/outputs/apk/debug/app-debug.apk` (약 51 MB, 4개 ABI `arm64-v8a / armeabi-v7a / x86 / x86_64` 포함)
- `aapt2 dump badging`: `package=com.example.arianav`, `minSdkVersion=26`, `targetSdkVersion=35`, `versionCode=6`, `versionName=1.2.0` 확인. `aapt2 dump xmltree`로 `res/layout/activity_main.xml` 최상위 배경 아래 첫 자식이 `FrameLayout(@id/mapContainer)`이며 `org.maplibre.android.maps.MapView`가 없음을 확인. 매니페스트에 `application android:name=.AriaApplication`, `allowBackup=false`, `dataExtractionRules`·`fullBackupContent`·`networkSecurityConfig` 반영 확인
- **`lintDebug` 성공 (1.2.0)**: 오류 0건 (한국어 하드코딩 문자열·미사용 리소스 등 경고만 남음)
- **v1.2.0 API 실호출 확인(curl)**: Photon `강남역`/`주유소`/`기흥동탄IC` 응답 파싱 정상, Nominatim `화성시 기산동` 좌표(37.2208, 127.0475) 정상, OSRM 화성 기산동(37.2055, 127.0330)→수원역(37.2658, 126.9997) 응답 `code=Ok`·9.02km·175개 폴리라인 좌표·15개 step 정상, FOSSGIS 백업 라우터 응답 `code=Ok` 확인. Overpass는 확인 시점에 공개 서버가 일시 과부하(502/타임아웃)여서 여러 미러 순차 시도 구조로 두었고, 정상 응답 시 쿼리 문법이 동작함을 확인했습니다.
- **보안 확인**: 소스·리소스·gradle 파일에 API 키/String 하드코딩 없음, AI 키는 `AppPreferences`→`ApiKeyCipher`(Android Keystore AES-256-GCM) 암호문만 저장
- **GitHub Actions 성공 (1.2.0)**: 커밋 `9acc33bafff5c7d2562c5030aea9071563a2a9e3` 푸시 후 `Build Android APK` 워크플로 성공(실행 URL `https://github.com/gyeongseok54-alt/K7-Premier-NAV/actions/runs/51339592477`), `AriaNav-debug-apk` Artifact(약 21.9 MB zip, 만료 전) 생성 확인. 루트 `.github/workflows/build-apk.yml`은 수정하지 않았고 `android/` 미러가 빌드됐습니다.
- **APK SHA-256 (로컬 빌드 `AriaNav-debug.apk`)**: `d0d393907a0317872f1a507560ce8de537c0edd1772a40a9f0638d8050aa0f65`
- 이미지·문서용 파일 위치:
  - `projects/aria-nav/AriaNav-debug.apk`
  - `projects/aria-nav/AriaNav_Android_Project.zip`
  - `projects/aria-nav/API_AND_OFFLINE.md`

### 로컬 빌드 명령

```bash
export JAVA_HOME=/path/to/jdk-17
export ANDROID_HOME=/path/to/android-sdk   # platform android-35, build-tools 35.0.0
export ANDROID_SDK_ROOT="$ANDROID_HOME"
cd android-project
./gradlew assembleDebug
```

이 작업 환경은 JVM의 `user.home`이 `?`로 해석되어 기본 디버그 키스토어를 찾지 못했으므로, 빌드 스크립트에 선택적 속성 `-PdebugKeystore=<keystore 경로>`를 추가했습니다. 지정하지 않으면 일반 Android Studio/GitHub Actions처럼 JDK가 만든 기본 디버그 키스토어를 사용합니다. GitHub 워크플로는 러너에서 임시 디버그 키스토어를 생성해 이 속성으로 전달합니다.

## 5. 설치 방법 (SM-P610)

1. 기존에 같은 패키지(`com.example.arianav`)의 예전 디버그 APK가 설치되어 있으면 서명이 달라 설치가 거절될 수 있습니다. 이 경우 먼저 제거합니다.
   ```bash
   adb uninstall com.example.arianav
   adb install -r AriaNav-debug.apk
   ```
2. 태블릿에 APK를 복사해 설치하는 경우: 설정 → 보안/애플리케이션 → **출처를 알 수 없는 앱 설치** 허용 후 파일 관리자에서 `AriaNav-debug.apk` 실행. (이미지가 다른 태블릿은 USB 디버깅 후 `adb install -r` 권장)
3. 첫 실행 후 지도가 보이면 준비 완료입니다. 인터넷이 필요한 시점은 지도 타일, 검색, 경로탐색, 오프라인 지도 다운로드입니다.

### SM-P610 실행 체크리스트

- [ ] 가로 화면에서 상단 검색 바/빠른 칩, 우측 2D·3D/나침반/확대/축소/내 위치/설정/아리아 버튼이 겹치지 않는지 확인
- [ ] 지도가 로딩 배너 후 사라지고 서울 도심 확대 시 도로·건물·한글 지명이 보이는지 확인
- [ ] 지도 로딩 실패 시 오류 배너의 **재시도** 버튼이 동작하는지 확인 (Wi‑Fi를 잠시 끄고 테스트)
- [ ] 위치 권한 허용 후 **내 위치** 버튼으로 현재 위치 마커와 카메라 이동 확인
- [ ] “강남역”, “ㄱㄴㅇ” 검색 → 결과 선택 → 실제 도로 파란 경로선과 대안 경로 표시 확인
- [ ] **모의주행 시작** → 1x/2x/5x/10x, 일시정지/재개, 회전 안내 카드·음성·도착 후 종료 확인
- [ ] **실제주행 시작** → GPS 켜짐·위치 권한·알림 권한 허용 → 상태 알림과 실시간 속도/남은 거리 확인
- [ ] 볼륨 버튼·음성 안내 ON/OFF가 TTS에 반영되는지 확인
- [ ] 마이크 버튼으로 “아리아, 가까운 주유소 찾아줘”, “집으로 안내”, “3D 전환” 테스트
- [ ] 설정 → 아리아 상시 듣기 ON 시 마이크/알림 권한, 배터리 소모 안내 확인. 제조사 제한으로 실패해도 버튼 호출은 되는지 확인
- [ ] 설정 → 오프라인 지도 관리에서 서울 등 권역 다운로드 진행률·저장 용량·삭제 확인 (Wi‑Fi 권장)
- [ ] **1.1.0 시작 확인**: 앱을 눌러 바로 열리는지(종료되지 않는지), 지도가 뜨지 않아도 상단 배너와 함께 앱이 살아 있는지 확인. 강제로 비정상 종료 후 재실행 시 크래시 다이얼로그·안전 모드 동작 확인
- [ ] **1.1.1 크래시 수정 확인**: 앱 실행 시 `InflateException`/`MapLibreConfigurationException` 없이 바로 메인 화면이 열리고 지도가 표시되는지 확인. 설정 → 오프라인 지도 화면도 정상 진입되는지 확인
- [ ] **1.1.2 크래시 수정 확인**: 앱 실행 직후 `IllegalStateException: Cannot change whether this adapter has stable IDs...` 없이 메인 화면이 열리고, 검색 바를 눌러 검색 결과 목록이 표시되는지 확인
- [ ] 설정 → **아리아 AI (LLM API) 설정**: 제공자 선택 시 URL·모델 자동 채움, API 키 입력·저장(키 칸 비워짐, “API 키: 저장됨” 표시), **연결 테스트** 성공/실패 메시지와 응답 시간, **키 삭제** 확인
- [ ] AI 사용 ON + 키 저장 후 자연어 질문(예: “지금 주변 설명해줘”, “3d로 바꾸고 확대해줘”) → 상단 카드에 `[AI 답변 중...]` → `아리아 · AI` 짧은 답변 + TTS + 해당 동작 실행, 실패 시 로컬 폴백 확인
- [ ] 앱을 회전(가로↔세로)해도 지도와 검색 패널이 깨지지 않는지 확인
- [ ] **1.2.0 다크 HUD**: 주행 시작 시 상단 슬림 바(시계·GPS), 좌측 3단 카드(회전 안내·도착 예정·속도계), 하단 위치 알약, 우측 다크 컨트롤, 풀와이드 다크 도크(메뉴/검색/즐겨찾기/최근목적지/설정/종료)가 겹치지 않고 표시되는지 확인
- [ ] **1.2.0 지도 스타일**: 기본이 어두운 3D 건물 지도이고 도로/경로(발광 블루)/건물/한글 지명이 또렷한지, 설정에서 “주간 밝은 지도 테마”를 켜면 밝은 스타일로 바뀌는지 확인
- [ ] **1.2.0 설정 버튼**: 지도 화면 우측/도크의 **설정**을 눌러도 앱이 튕기지 않고 설정 화면이 열리는지 확인. 실패 시 토스트와 `Android/data/com.example.arianav/files/last_crash.txt` 확인
- [ ] **1.2.0 안전 알림**: 경로 탐색 후 단속 카메라/학교 마커가 보이고, 접근 시 상단 경고 배지 + 한국어 TTS(“전방 …미터 앞 과속 단속 주의 구간입니다.” / “어린이 보호구역입니다. 서행하세요.”)가 1회 재생되는지, 설정 토글로 꺼지는지 확인
- [ ] **1.2.0 제한속도 표지**: OSM maxspeed가 있는 도로에서 숫자가 표시되고, 없는 곳에서는 `--`로 표시되는지 확인
- [ ] **1.2.0 검색/경로**: “강남역”, “기흥동탄IC”, “화성시 기산동”, “주유소” 검색 → 경로 비교 카드(추천/대안) → **안내 시작**(블루)/**모의주행**(에메랄드) → 1x/2x/5x/10x·일시정지·종료 확인. GPS 이력이 없을 때 출발지가 지도 중심/서울시청으로 표시되는지 확인

## 6. 아직 검증하지 못한 항목 (정직 고지)

**이 환경에는 SM-P610이나 Android 에뮬레이터가 없어서 앱을 실제로 설치·실행하지 못했습니다.** 또한 LLM API 키가 없어 실제 AI 응답 호출도 하지 못했습니다. 따라서 아래 항목은 빌드·컴파일·정적 분석까지만 통과했고 **실기기 확인이 필요합니다**.

- **v1.0.0 실행 즉시 종료의 실제 원인 확정**: 코드 감사에서 가장 유력한 원인은 `MapLibre.getInstance()`의 네이티브 라이브러리 로드 실패(`UnsatisfiedLinkError`) 전파로 판단했고 방어 조치를 넣었지만, 실기기 logcat으로 확정하지는 못했습니다. 그래도 종료된다면 앱이 남기는 `last_crash.txt`(`Android/data/com.example.arianav/files/last_crash.txt` 또는 내부 `files/last_crash.txt`)와 `adb logcat -b crash`를 보내 주세요.
- **v1.2.0 다크 HUD·내비 전용 지도**: 새 레이아웃(`activity_main.xml`)과 `MapStyleStyler`를 실기기에서 직접 눈으로 확인하지 못했습니다. 레이어 ID는 OpenFreeMap Liberty(111개)와 CARTO Dark Matter(95개)의 실제 JSON을 curl로 받아 대조했고, 모든 레이어 호출은 try/catch로 감쌌지만 기기 렌더링·겹침·글자 크기는 SM-P610에서 확인이 필요합니다.
- **v1.2.0 설정 화면 크래시**: 과거 Material3 전용 `MaterialSwitch` 인플레이션 실패 가능성을 제거(AppCompat `SwitchCompat`)하고 단계별 try/catch로 격리했지만, 실기기 logcat으로 원인을 재현·확정하지는 못했습니다. 그래도 튕긴다면 `last_crash.txt`와 `adb logcat -b crash`를 보내 주세요.
- **v1.2.0 과속 단속/어린이 보호구역/제한속도**: OSM 기여 데이터 기반이라 실제 단속 카메라·보호구역·제한속도와 다를 수 있고, 실시간 정보가 아닙니다. Overpass 공개 서버는 확인 시점에 일시 과부하(502)가 있어 실호출 결과를 완전히 검증하지 못했습니다(쿼리 문법은 확인). 값이 없으면 마커 없음/`--`로 표시됩니다.
- **아리아 AI**: 실제 OpenAI/Gemini/호환 서버 응답 호출, 설정의 `연결 테스트` UI, 응답 JSON에 따른 앱 동작·TTS 재생, 잘못된 키·한도 초과·타임아웃 실패 시 폴백
- **크래시 리포터·안전 모드**: 실제 크래시 후 다음 실행 다이얼로그·자동 안전 모드·정상 모드 재시작 동작
- MapLibre 지도 렌더링, Liberty/Dark Matter 스타일, 오프라인 타일 다운로드 실제 완료·오프라인 표시
- 기기의 TTS 한국어 음성, SpeechRecognizer 한국어 인식, 상시 듣기 마이크 포그라운드 서비스
- 실제 GPS 취득 정확도, 60m 이탈 감지·15초 재탐색, 속도 표시
- Overpass/Nominatim/Photon/OSRM 공개 엔드포인트의 실사용 응답 속도·속도 제한·일시 차단
- SM-P610 4GB RAM에서의 장시간 주행 메모리·발열·배터리
- 가로/세로 회전 및 One UI의 백그라운드 제한 정책

또한 기능적 한계:
- 실시간 교통량·사고·공사·실시간 단속 정보는 없습니다. 단속 카메라/어린이 보호구역/제한속도는 공개 OSM(Overpass) 참고 데이터이며, OSRM 공개 데모 서버의 경로·시간은 교통을 반영하지 않습니다.
- 오프라인 지도는 **표시용 타일**만 저장합니다. 오프라인 경로 탐색(OSRM/Valhalla 로컬 그래프)과 오프라인 검색은 포함되지 않았습니다.
- 공개 지도/검색 API는 무료 공용 서비스라 이용약관과 호출 제한을 확인해야 하며, 상용 배포 전에는 자체 타일·라우팅 서버로 교체하는 것이 안전합니다.
- 아리아 AI는 사용자가 설정에 키를 넣고 켰을 때만 동작하는 선택 기능이며, 제공자 요금·정책은 사용자 계정에 따릅니다. 키가 없거나 토글 OFF면 기기 내 규칙 파서만으로 동작합니다.

## 7. 문서

- [API_AND_OFFLINE.md](API_AND_OFFLINE.md) — 사용한 무료 엔드포인트, 요청 조건, 권한, 오프라인 권역/줌 범위, 오프라인 경로 한계, **아리아 AI(LLM API) 설정·JSON 스키마·보안·요금**, **시작 안정성(크래시 리포터·안전 모드)**
