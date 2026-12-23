# ARIA NAV — API·권한·오프라인·AI 확장 참고 문서

이 문서는 `com.example.arianav` 1.2.0 구현에서 실제로 호출하는 공개 API, 필요한 권한, 오프라인 지도 동작 범위, v1.2.0 내비게이션 전용 지도 스타일·안전 알림(과속 단속/어린이 보호구역/제한속도), 그리고 향후 AI API를 붙이는 방법을 정리합니다. 2026-12-23 기준으로 이 환경에서 curl HTTP 200을 확인한 URL도 함께 표시했습니다.

## 1. 지도 스타일 (MapLibre GL Android 11.8.0)

| 용도 | URL | 확인 |
|---|---|---|
| 주간 밝은 테마(설정 ON) | `https://tiles.openfreemap.org/styles/liberty` | curl HTTP 200, 레이어 111개 |
| 밝은 대안(미사용) | `https://tiles.openfreemap.org/styles/bright` | curl HTTP 200 |
| 기본 다크 3D 내비(야간) | `https://basemaps.cartocdn.com/gl/dark-matter-gl-style/style.json` | curl HTTP 200, 레이어 95개 |

- 기존 `https://demotiles.maplibre.org/style.json`은 제거했습니다. 이 스타일은 저줌 세계 윤곽선용이라 서울 zoom 12~15에서 도로·건물·지명이 없는 단색 배경만 보입니다.
- 야간 스타일은 CARTO Dark Matter이며, 저작권 표시는 MapLibre attribution UI에 포함됩니다. OpenFreeMap/CARTO/OpenStreetMap 약관을 상용 배포 전에 확인하세요.
- 로딩 상태는 `MapView` 위 오버레이 배너로, 오류는 `MapView.addOnDidFailLoadingMapListener`로 받아 재시도 버튼을 보여줍니다.
- 앱은 `INTERNET`, `ACCESS_NETWORK_STATE` 권한을 사용합니다.

## 2. 검색·주변·경로 엔드포인트

| 기능 | 엔드포인트/요청 | 구현 조건 |
|---|---|---|
| 전국 자동완성 | `GET https://photon.komoot.io/api/?q={query}&lang=default&limit=10&bbox=124.5,33.0,132.0,38.7&lat={lat}&lon={lon}` | 한국 bbox·위치 편향. `User-Agent: AriaNav/1.2 (Android)`, connect/read 10초. 한국 좌표(대략 lat 32~39.5, lon 124~133)와 `KR`만 남김. 0건/오류/4개 미만이면 Nominatim 폴백 |
| 주소 보조 | `GET https://nominatim.openstreetmap.org/search?q={query}&format=json&countrycodes=kr&accept-language=ko&addressdetails=1&limit=5` | `User-Agent: AriaNav/1.2 (Android)`, 10초 타임아웃. Photon 결과가 4개 미만일 때 자동 폴백 |
| 주변 장소 | `POST https://overpass-api.de/api/interpreter` `data=[out:json][timeout:20];(node["amenity"="fuel"](around:4000,lat,lon);way[...];);out center tags 35;` | 카테고리 `fuel/parking/restaurant/cafe/convenience`, 현재 위치(없으면 지도 중심) 반경 4km, 직선거리순. 실패 시 Photon으로 대체 |
| 실제 도로 경로 | `GET https://router.project-osrm.org/route/v1/driving/{lon1},{lat1};{lon2},{lat2}?overview=full&geometries=geojson&steps=true&alternatives=true` | GeoJSON 실제 도로 폴리라인 + `legs[].steps[]` 파싱, 최대 3개 경로. `User-Agent: AriaNav/1.2 (Android)`, connect 10초/read 15초. 실패 시 `https://routing.openstreetmap.de/routed-car/route/v1/driving/...` 자동 폴백 |
| 역지오코딩(음성 위치) | `GET https://photon.komoot.io/reverse?lat={lat}&lon={lon}&lang=default` | “현재 위치 알려줘”에서 지명 표시. 실패하면 좌표를 말함 |

### 호출 예절·제약

- 검색 입력은 280ms 디바운스 후 호출하며, 새 입력이 들어오면 이전 코루틴을 취소합니다.
- Photon·Nominatim·Overpass는 공개 커뮤니티 서비스입니다. Nominatim은 초당 1회 수준, Overpass는 대량 호출을 피해야 합니다. 상용 배포 시 자체 호스팅 또는 계약 API로 바꾸세요.
- OSRM `router.project-osrm.org`는 데모 서버로 SLA가 없고 실시간 교통을 반영하지 않습니다. 다수 사용자 동시 호출·수백 km 장거리 경로에서 느려지거나 제한될 수 있습니다.
- 초성/로컬 검색(`ㄱㄴㅇ`)은 외부 API에 보내지 않고 로컬 즐겨찾기·최근 목적지(좌표가 있는 항목)·17개 내장 거점(서울역, 강남역, 여의도역, 판교역, 수원역, 인천국제공항, 부산역, 대전역, 동대구역, 광주송정역, 제주국제공항, 서울시청, 기흥동탄IC, 기흥IC, 동탄역, 화성시청, 화성시 기산동)만 검색합니다. 온라인 검색이 실패해도 이 로컬 풀을 즉시 보여주며 오류 원인을 상태 문구에 함께 표시합니다.
- 경로 이탈 판정은 `GeoMath.projectToPolyline`의 최단거리 > 60m, 자동 재탐색은 15초 쿨다운. OSRM 재요청 실패 시 기존 경로 유지 안내.
- **출발지 우선순위(v1.2.0)**: 최근/실제 GPS 위치 → 현재 지도 중심 → 기본 위치(서울시청 37.5665, 126.9780). `previewOrigin` 텍스트와 토스트로 어떤 출발지인지 명시합니다.
- **경로 요약(v1.2.0)**: `summary`는 `추천`/`대안 N`, `via`는 OSRM 각 step의 도로명 상위 2개를 `·`로 이어 경로 비교 카드에 표시합니다.

## 3. Android 권한과 포그라운드 서비스

| 권한 | 사용처 | 요청 시점 |
|---|---|---|
| `INTERNET`, `ACCESS_NETWORK_STATE` | 지도·검색·경로·오프라인 다운로드 | 설치 시 |
| `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION` | 내 위치, 실제 GPS 주행, 경로 출발지 | 내 위치·경로 출발지 확인·실제주행 시작 시 |
| `POST_NOTIFICATIONS` (API 33+) | 주행/상시 듣기 포그라운드 알림 | 실제주행 시작 시, 상시 듣기 켤 때 |
| `RECORD_AUDIO` | 버튼 음성 인식, “아리아” 상시 듣기 | 아리아 버튼 첫 사용, 상시 듣기 켤 때 |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_LOCATION` | `NavigationForegroundService` (`foregroundServiceType="location"`) | 매니페스트 |
| `FOREGROUND_SERVICE_MICROPHONE` | `AriaWakeService` (`foregroundServiceType="microphone"`) | 매니페스트 |
| `WAKE_LOCK` | 포그라운드 서비스 유지 보조 | 매니페스트 |

- Android 10(Q) 이상에서 `startForeground(..., type)`를 사용합니다. 마이크 서비스 타입 상수는 API 30(R)부터 적용되므로 API 29 이하에서는 2인자 `startForeground`로 안전 처리합니다.
- Android 12+ 백그라운드에서 포그라운드 서비스 시작 제한을 피하기 위해, 앱 화면이 보이는 상태에서만 서비스를 시작합니다. 알림의 “끄기/주행 종료” 액션으로 즉시 중지할 수 있습니다.
- 상시 듣기는 배터리 소모가 크고 제조사 정책에 따라 제한될 수 있음을 설정 화면에 표시합니다. 서비스 시작 실패·권한 거부 시 설정을 자동 해제하고, 지도 화면의 아리아 버튼 호출은 별도 `SpeechRecognizer`로 독립 동작합니다.
- 버튼 음성 인식을 시작할 때 상시 서비스가 켜져 있으면 `ACTION_PAUSE`로 8초간 마이크를 양보하게 합니다.

## 4. 오프라인 지도 (MapLibre `OfflineManager`)

사용 클래스:
- `OfflineManager.getInstance(context)`
- `OfflineTilePyramidRegionDefinition(styleUrl, LatLngBounds, minZoom, maxZoom, pixelRatio)`
- `createOfflineRegion(definition, metadata, callback)` → `region.setDownloadState(STATE_ACTIVE)`
- `region.setObserver(...)`의 `onStatusChanged(OfflineRegionStatus)`로 `completedResourceCount`, `completedResourceSize`, `requiredResourceCount`, `isComplete`, `downloadState` 감시
- `region.setDownloadState(STATE_INACTIVE)`로 일시정지/재개, `region.delete(...)`로 삭제
- 메타데이터 JSON `{"id":"seoul","name":"서울"}`으로 앱 재시작 후 권역 매핑.

| ID | 권역 | 대략 바운딩 박스 (S, W, N, E) | 줌 범위 |
|---|---|---|---|
| `seoul` | 서울 | 37.42, 126.80, 37.70, 127.20 | 10–14 |
| `gyeonggi_south` | 경기 남부·화성·수원 | 36.95, 126.70, 37.35, 127.15 | 9–13 |
| `gyeonggi_north` | 경기 북부 | 37.55, 126.75, 37.95, 127.35 | 9–13 |
| `incheon` | 인천 | 37.32, 126.45, 37.65, 126.85 | 10–14 |
| `busan` | 부산 | 35.00, 128.90, 35.30, 129.30 | 10–14 |
| `daejeon` | 대전 | 36.20, 127.25, 36.50, 127.55 | 10–14 |
| `daegu` | 대구 | 35.75, 128.45, 36.05, 128.75 | 10–14 |
| `gwangju` | 광주 | 35.05, 126.70, 35.30, 127.00 | 10–14 |
| `jeju` | 제주 | 33.20, 126.15, 33.60, 126.90 | 9–13 |

### 저장 용량과 오프라인 한계

- 실제 다운로드 타일 수·용량은 OpenFreeMap 벡터 타일 구조, 스타일의 소스·스프라이트·글리프에 따라 달라집니다. 앱은 **추정치를 가장하지 않고** MapLibre가 보고하는 실제 `completedResourceSize`와 리소스 개수만 표시합니다. Wi‑Fi에서 받는 것을 권장합니다.
- 오프라인 영역 정의는 주간 Liberty 스타일 URL로 고정됩니다. 야간 모드에서도 캐시를 활용하려면 같은 스타일을 쓰거나 야간 스타일에 대한 별도 오프라인 권역을 정의해야 합니다(현재는 주간 스타일 기준).
- **오프라인 경로 탐색 미구현**: 경로는 OSRM 온라인 요청으로 계산합니다. 오프라인에서 지도 표시·확대는 가능하지만, 목적지 검색과 경로 안내는 인터넷이 필요합니다. 오프라인 라우팅을 추가하려면 OSRM/Valhalla의 한국 그래프를 기기에 넣고 로컬 HTTP/네이티브 엔진을 붙이는 별도 작업이 필요하며, APK 크기가 크게 늘어납니다.
- 오프라인 타일은 MapLibre가 앱 전용 저장소에 보관하며, **삭제** 시 해당 권역의 다운로드분만 제거합니다.

## 5. 아리아 AI (LLM API) 연동 — 1.1.0부터 연결됨

1.0.0까지는 규칙 파서만 사용했습니다. 1.1.0부터 **사용자가 앱 설정 화면에 직접 입력한 API 키**로 OpenAI 호환 Chat Completions API를 호출하는 선택 기능이 들어 있습니다. 앱 소스·리소스·BuildConfig·gradle.properties에는 키를 전혀 넣지 않습니다.

### 5.1 지원 제공자와 기본값

| 제공자 (스피너) | 엔드포인트 (기본값) | 기본 모델 | 인증 |
|---|---|---|---|
| OpenAI | `https://api.openai.com/v1/chat/completions` | `gpt-4o-mini` | `Authorization: Bearer <key>` |
| Google Gemini (OpenAI 호환) | `https://generativelanguage.googleapis.com/v1beta/openai/chat/completions` | `gemini-2.0-flash` | `Authorization: Bearer <key>` |
| 직접 입력 (OpenAI 호환) | 사용자 입력 (Groq·OpenRouter·Together·Ollama 등) | 사용자 입력 | `Authorization: Bearer <key>` |

- 직접 입력은 base URL만 넣어도 `/chat/completions`를 붙여 호출합니다(이미 전체 경로면 그대로 사용).
- **보안상 HTTPS만 허용**하며, 기기 내부 루프백(`localhost`, `127.0.0.1`)만 HTTP를 허용합니다(`res/xml/network_security_config.xml`). 같은 Wi‑Fi의 PC에서 도는 `http://192.168.x.x:11434` Ollama는 차단됩니다 — HTTPS 리버스 프록시/터널을 쓰거나, 키가 필요 없는 로컬 서버라도 임의 문자열을 키로 입력하세요(키가 비어 있으면 AI 호출을 하지 않음).
- 요청 타임아웃: 연결 10초, 응답 15초. 실패하면 한국어 오류를 표시/안내하고, `실패 시 로컬 명령으로 폴백`이 켜져 있으면 규칙 파서 결과로 처리합니다.
- HTTP 오류 안내: 401 키 오류, 403 권한/결제/지역 제한, 404 URL·모델 오류, 429 한도/크레딧 초과, 5xx 서버 오류, 네트워크·타임아웃 오류. 401/403 응답 본문은 키 일부가 섞일 수 있어 표시하지 않습니다.

### 5.2 설정 방법 (설정 → 아리아 AI (LLM API) 설정)

1. **AI 사용** 토글 ON.
2. **제공자** 선택 → 엔드포인트 URL·모델명이 자동으로 채워집니다(직접 입력은 빈 칸).
3. 필요하면 URL·모델명을 수정하고 **API 키** 입력 → **저장**.
4. **연결 테스트**: 실제로 짧은 테스트 요청을 보내 성공/실패 이유와 응답 시간(ms)을 표시합니다(토글 OFF여도 테스트 가능).
5. **키 삭제**: 저장된 키를 지웁니다. 키 입력 칸은 저장 후 비워지고, 저장된 키는 다시 화면에 표시하지 않습니다.

### 5.3 키 저장·보안

- 키는 기기 내부 `AppPreferences`(`aria_nav_prefs`)에 **Android Keystore AES-256-GCM**으로 암호화한 암호문만 저장합니다(`data/ApiKeyCipher.kt`, 별칭 `aria_nav_llm_api_key_v1`). 평문 키는 디스크·로그·BuildConfig·리소스에 남지 않습니다.
- `AndroidManifest.xml`에 `android:allowBackup="false"`, `dataExtractionRules`, `fullBackupContent`로 앱 데이터 백업/기기 이전에서 `aria_nav_prefs.xml`을 제외했습니다.
- API 키는 사용자가 고른 엔드포인트의 Authorization 헤더로만 전송됩니다. 발화 내용과 현재 상태 컨텍스트(위치 좌표 소수 4자리, 목적지 이름·주소, 주행 상태, 남은 거리·시간, 3D/2D, 집/회사 설정 여부, 확대 단계)가 그 제공자에게 전송됩니다. 연락처·계정 등은 보내지 않습니다.
- 앱은 키 값을 로그(logcat)·오류 메시지·화면에 출력하지 않습니다.
- 요금: OpenAI·Gemini는 계정의 유료/무료 한도에 따릅니다. 호출 시 제공자 요금이 발생할 수 있으며 앱은 비용을 표시하지 않습니다. 무료 사용을 원하면 Groq·OpenRouter 무료 모델이나 로컬 Ollama(HTTPS 터널)를 직접 입력으로 쓰세요.

### 5.4 하이브리드 라우팅

- `AriaCommandParser`가 인식하는 명확한 단축 명령(집/회사, 주변 카테고리, 목적지 설정, 경로 안내 시작/종료, 확대/축소, 3D/2D, 모의주행 시작/종료, 현재 위치 — 13종)은 **기기 내부에서 즉시 실행**(0원, 네트워크 없음)합니다.
- `AI 사용 ON && 키 저장됨`이고 발화가 규칙으로 해석되지 않거나(Unknown) 두 동작을 이어 말한 복합 요청(…하고/한 후/하면서/그리고 등)이면 `AriaLlmClient.ask()`로 보냅니다. 응답 `reply`는 카드와 TTS로 읽고, `action`을 실제 앱 동작으로 실행합니다.
- 카드: 화면 상단(빠른 칩 아래)에 `[AI 답변 중...]` → 응답 후 `아리아 · AI` + 짧은 reply 표시(9초 뒤 자동 숨김, X로 닫기). 상태 알약에도 `AI 답변 중...` 표시.

### 5.5 JSON 액션 스키마

시스템 프롬프트는 LLM에 JSON 객체 하나만 출력하도록 지시합니다.

```json
{"reply": "한국어 1~2문장(80자 이내)", "action": "none", "query": "선택"}
```

| action | 앱 동작 | query |
|---|---|---|
| `none` | reply만 말함 | — |
| `search` | 검색 패널을 열고 결과 목록 표시 | 검색어 |
| `navigate` | 검색 후 첫 결과로 경로 계산(안내 준비) | 검색어 |
| `nearby` | 반경 4km 주변 검색 | 주유소/주차장/음식점/카페/편의점 |
| `start_sim` / `stop_sim` | 모의주행 시작(경로 있을 때) / 종료 | — |
| `zoom_in` / `zoom_out` | 지도 확대/축소 | — |
| `mode_3d` / `mode_2d` | 3D/2D 전환 | — |
| `go_home` / `go_work` | 집/회사로 경로 계산(미설정이면 검색 패널로 등록 유도) | — |
| `current_location` | 현재 위치 갱신(주소 요약 캐시) | — |
| `stop_nav` | 경로 안내 종료 | — |

- 허용되지 않은 action 문자열은 `none`으로 처리합니다. JSON 파싱 실패·코드 펜스(```)로 감싼 응답은 펜스를 벗기거나 일반 텍스트 전체를 `reply`로 읽어 줍니다.
- 시스템 프롬프트에 현재 상태 컨텍스트(현재 위치/주소 요약, 주행 상태, 활성 목적지·남은 거리·시간, 경로 계산 여부, 3D/2D, 집/회사 저장 여부, 확대 단계)를 함께 보냅니다.

### 5.6 실기기 미검증

- 이 환경에는 API 키도, SM-P610/에뮬레이터도 없어 **실제 LLM 응답 호출·TTS 재생·연결 테스트 UI는 검증하지 못했습니다.** 컴파일·Gradle `assembleDebug`·`lintDebug` 통과와 파싱 로직 정적 검토까지만 확인했습니다.
- 각 제공자 API의 실제 응답 형식·모델명(예: `gemini-2.0-flash` 제공 여부)·요금 정책은 실기기에서 `연결 테스트`로 확인해야 합니다.

## 6. 시작 안정성 (1.1.0) — v1.0.0 실행 즉시 종료 대응

v1.0.0이 SM-P610에서 설치 후 켜자마자 종료된다는 피드백을 받아 시작 경로를 감사했습니다.

- **가장 유력한 원인(코드 분석 기반 추정)**: `MapLibre.getInstance()`/`MapView` 초기화 시 네이티브 라이브러리 로드 실패. MapLibre 11.8.0의 `LibraryLoader.load()`는 `UnsatisfiedLinkError`를 내부에서 삼키고 로그만 남긴 뒤, `MapLibre.getInstance()` 안의 `ConnectivityReceiver.instance` → `NativeConnectivityListener.initialize()`에서 처리되지 않은 `UnsatisfiedLinkError`로 앱이 즉시 종료되는 알려진 문제가 있습니다(maplibre-native #2907, #3839 등). v1.0.0은 `onCreate` 첫 줄에서 `MapLibre.getInstance(this)`를 try/catch 없이 호출해 이 경우 UI도 못 띄우고 종료됩니다. APK의 `.so`는 4 ABI 모두 포함·비압축·4096B 정렬 확인했으므로 정렬 문제는 아닙니다.
- **수정**: `MapLibre.getInstance()`와 `MapView` `onCreate/onStart/onResume/onPause/onStop/onLowMemory/onDestroy/onSaveInstanceState`, `getMapAsync`·스타일 로드 콜백을 모두 `Throwable` 단위로 감싸고, 실패 시 지도 없이 앱을 계속 사용하도록 배너로 원인을 표시합니다.
- **크래시 리포터**: `AriaApplication`이 전역 `UncaughtExceptionHandler`로 스택을 `filesDir/last_crash.txt` 및 `getExternalFilesDir(null)/last_crash.txt`에 저장(기기·Android 버전·ABI·앱 버전 포함)하고, 다음 실행 때 다이얼로그로 원문(길게 눌러 선택/복사 버튼)을 보여 줍니다.
- **자동 안전 모드**: 시작 시 "startup pending" 플래그를 켜고 지도 객체 생성 성공 시 해제합니다. 지도 초기화가 끝나기 전에 프로세스가 사라지면(네이티브 SIGSEGV 등 Java가 잡지 못하는 경우 포함) 다음 실행은 안전 모드로 열립니다(지도 엔진 건너뜀). 배너의 **정상 모드로 다시 시작** 버튼으로 다시 시도합니다. 레이아웃 인플레이션 자체가 실패하면 최소 비상 화면(오류 원문·다시 시도·안전 모드·복사)을 표시합니다.
- TTS(`GuidanceSpeaker`는 엔진 생성 실패 시 무음으로 계속), `SpeechRecognizer`(`AriaAssistant`), `SettingsActivity`, `OfflineMapActivity` 초기화도 각각 `Throwable`로 보호해 한 기능이 실패해도 앱 전체가 종료되지 않습니다.
- `android:enableOnBackInvokedCallback="true"`(Android 13 예측 뒤로가기)는 사용하지 않는 기능이라 제거해 기기별 호환 위험을 줄였습니다. `android:hardwareAccelerated="true"` 명시. 포그라운드 서비스 시작은 사용자 설정으로 상시 듣기를 켠 경우에만 호출되며 try/catch로 보호합니다.
- **미검증**: 이 환경에는 실기기가 없어 위 방어 조치의 실기기 동작(지도 정상 표시 여부, 크래시 다이얼로그, 안전 모드)은 확인하지 못했습니다. v1.1.0 설치 후에도 종료된다면 `/sdcard/Android/data/com.example.arianav/files/last_crash.txt`(또는 앱 내부 `files/last_crash.txt`)와 `adb logcat -b crash`를 보내 주세요.

## 6-1. `MapView` 인플레이션 크래시 수정 (1.1.1) — SM-P610 실제 스택트레이스 대응

v1.1.0이 SM-P610에서 다음과 같은 실제 크래시를 보고했습니다.

```
android.view.InflateException: Binary XML file line #12 in com.example.arianav:layout/activity_main: Error inflating class <unknown>
  at com.example.arianav.databinding.ActivityMainBinding.inflate(ActivityMainBinding.java:353)
  at com.example.arianav.MainActivity.initActivity(MainActivity.kt:258)
Caused by: org.maplibre.android.exceptions.MapLibreConfigurationException:
  Using MapView requires calling MapLibre.getInstance(Context context, String apiKey, WellKnownTileServer wellKnownTileServer) before inflating or creating the view.
  at org.maplibre.android.maps.MapView.initialize(MapView.java:132)
  at org.maplibre.android.maps.MapView.<init>(MapView.java:106)
```

- **원인**: `activity_main.xml`에 `<org.maplibre.android.maps.MapView>`가 포함되어 있어 `ActivityMainBinding.inflate()`가 `MapLibre.getInstance()`보다 먼저 `MapView` 생성자를 호출했습니다(v1.1.0은 `setupMap()` 안에서야 `getInstance()`를 호출). 안전 모드에서도 인플레이션이 지도를 건드려 동일하게 종료될 수 있었습니다.
- **수정(1.1.1)**:
  1. `activity_main.xml`의 `MapView`를 `<FrameLayout android:id="@+id/mapContainer" android:layout_width="match_parent" android:layout_height="match_parent" />`로 교체했습니다. 이제 ViewBinding 인플레이션은 MapLibre를 전혀 호출하지 않습니다.
  2. 정상 모드(`safeMode == false`)의 `MainActivity.setupMap(savedInstanceState)`에서만 `MapLibre.getInstance(applicationContext, null, WellKnownTileServer.MapLibre)`를 `try/catch(Throwable)` 안에서 호출합니다. MapLibre 11.8.0 AAR에서 `javap`로 확인한 실제 시그니처는 `getInstance(Context, String, WellKnownTileServer)`이고 `WellKnownTileServer.MapLibre` enum 값이 존재합니다. 같은 클래스 바이트코드를 확인한 결과 `INSTANCE`가 이미 있으면 새로 만들지 않고 옵션만 다시 적용하는 중복 호출 안전 구현입니다.
  3. 초기화 성공 후에만 `val mv = MapView(this)`를 코드로 생성하고 `b.mapContainer.addView(mv, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))`로 붙인 뒤 `mv.onCreate(savedInstanceState)`를 호출합니다. 실패하면 `mapView = null`로 두고 기존 오류 배너로 안내합니다.
  4. `MainActivity`의 `mapView`를 `private var mapView: MapView? = null`(nullable)로 변경하고 `onStart/onResume/onPause/onStop/onLowMemory/onDestroy/onSaveInstanceState`를 모두 `mapView?.let { ... try/catch(Throwable) }`로 안전 호출합니다. 액티비티 재실행(`handleRelaunchActivityLocally`) 시에도 `getInstance` 중복 호출과 nullable 생명주기를 모두 처리합니다. 매니페스트의 `MainActivity`는 `configChanges`(orientation|screenSize|screenLayout|smallestScreenSize|keyboardHidden)를 유지합니다.
  5. 다른 레이아웃 XML 전체를 grep해 `org.maplibre.android.maps.MapView`가 `activity_main.xml`에만 있었음을 확인했습니다. `activity_offline_map.xml`·`activity_settings.xml` 등에는 없습니다. `OfflineMapActivity`도 동일한 3인자 `MapLibre.getInstance(applicationContext, null, WellKnownTileServer.MapLibre)`를 `try/catch` 안에서 호출하도록 맞췄습니다.
  6. `AriaApplication.onCreate()`에서는 지도 엔진을 초기화하지 않았습니다. 안전 모드에서 지도 엔진을 "아예 건드리지 않는" 기존 정책을 지키기 위해서입니다.
- **빌드 검증(1.1.1)**: `assembleDebug` `BUILD SUCCESSFUL`(versionCode 4 / versionName 1.1.1), `lintDebug` 오류 0건, `aapt2 dump xmltree`에서 레이아웃 첫 자식이 `FrameLayout(mapContainer)`임을 확인. 실기기 실행은 이 환경에 기기가 없어 여전히 미검증입니다.

## 6-2. `setHasStableIds` 호출 순서 크래시 수정 (1.1.2) — SM-P610 실제 스택트레이스 대응

v1.1.1이 SM-P610에서 `MapView` 초기화를 통과한 직후 다음과 같은 실제 크래시를 보고했습니다.

```
java.lang.IllegalStateException: Cannot change whether this adapter has stable IDs while the adapter has registered observers.
	at androidx.recyclerview.widget.RecyclerView$Adapter.setHasStableIds(RecyclerView.java:7884)
	at com.example.arianav.MainActivity.setupSearch(MainActivity.kt:926)
	at com.example.arianav.MainActivity.initActivity(MainActivity.kt:277)
	at com.example.arianav.MainActivity.onCreate(MainActivity.kt:247)
```

- **원인**: `MainActivity.setupSearch()`에서 `b.searchResults.adapter = searchAdapter`로 RecyclerView에 어댑터를 먼저 붙여 옵저버(`RecyclerViewDataObserver`)가 등록된 상태에서 `searchAdapter.setHasStableIds(false)`를 호출했습니다. `RecyclerView.Adapter.setHasStableIds()`는 값이 같든 다르든 `hasObservers()`가 true이면 `IllegalStateException`을 던집니다.
- **수정(1.1.2)**:
  1. `MainActivity.setupSearch()`에서 `searchAdapter.setHasStableIds(false)`를 `b.searchResults.adapter = searchAdapter` **이전**으로 이동했습니다. (기본값도 false이지만 의도를 명시적으로 남기고 순서를 올바르게 유지)
  2. `grep -rn "setHasStableIds" app/src/` 결과 `MainActivity.kt`의 이 1곳뿐임을 확인했습니다. `OfflineMapActivity`(OfflineRegionAdapter)·`SettingsActivity`(ArrayAdapter)는 `setHasStableIds`를 호출하지 않으며 어댑터를 붙인 뒤 어댑터 설정을 바꾸는 같은 패턴이 없습니다.
  3. `initActivity()`의 `setupSearch()` 이후 경로(`setupListeners`·`setupBackNavigation`·`AriaAssistant`·`NavigationBus`·`registerWakeReceiver`·`adjustResponsiveWidths`·`setupMap`)를 훑어 View/Adapter/MapLibre 초기화 순서 문제가 없음을 확인했습니다. `setupMap()`은 `MapLibre.getInstance()` → `MapView(this)` 생성 → `mapContainer.addView` → `mv.onCreate()` 순서 그대로입니다.
- **빌드 검증(1.1.2)**: `assembleDebug` `BUILD SUCCESSFUL`(versionCode 5 / versionName 1.1.2), `lintDebug` 오류 0건, `aapt2 dump badging`에서 `versionCode=5`·`versionName=1.1.2` 확인. 실기기 실행은 이 환경에 기기가 없어 여전히 미검증입니다.

## 7. 이 환경에서 실제로 확인한 것 / 못 한 것

- **확인함(1.1.2)**: Gradle `assembleDebug` 실제 성공, `app-debug.apk` 생성(약 50 MB), `aapt2 dump badging`에서 `versionCode=5`, `versionName=1.1.2` 확인, `setHasStableIds` 호출이 어댑터 부착 이전 1곳뿐임을 grep으로 확인, `lintDebug` 통과(오류 0건, 경고만), GitHub Actions `Build Android APK` 성공 및 `AriaNav-debug-apk` Artifact 생성 확인.
- **확인함(1.1.1)**: Gradle `assembleDebug` 실제 성공, `app-debug.apk` 생성(약 50 MB), `aapt2 dump badging`에서 `versionCode=4`, `versionName=1.1.1`, `minSdk 26`, `targetSdk 35` 확인, `aapt2 dump xmltree`에서 `activity_main.xml`에 `MapView`가 없고 `FrameLayout(@id/mapContainer)`가 첫 자식임을 확인, `lintDebug` 통과(오류 0건, 경고만), source/리소스에 API 키 하드코딩 없음.

- **확인함(1.1.1)**: Gradle `assembleDebug` 실제 성공, `app-debug.apk` 생성(약 50 MB), `aapt2 dump badging`에서 `versionCode=4`, `versionName=1.1.1`, `minSdk 26`, `targetSdk 35` 확인, `aapt2 dump xmltree`에서 `activity_main.xml`에 `MapView`가 없고 `FrameLayout(@id/mapContainer)`가 첫 자식임을 확인, `lintDebug` 통과(오류 0건, 경고만), source/리소스에 API 키 하드코딩 없음.
- **확인함(1.1.0)**: Gradle `assembleDebug` 실제 성공, `app-debug.apk` 생성, `aapt2 dump badging`에서 `versionCode=3`, `versionName=1.1.0`, 매니페스트에 `AriaApplication`·`allowBackup=false`·`networkSecurityConfig` 반영, `lintDebug` 통과(오류 0건, 경고만).
- **확인함(1.2.0)**: Gradle `assembleDebug`·`lintDebug` 성공(오류 0건), `aapt2 dump badging`에서 `versionCode=6`·`versionName=1.2.0` 확인, `activity_main.xml`에 `MapView` 없이 `FrameLayout(@id/mapContainer)` 유지, `setHasStableIds` 호출이 어댑터 부착 이전 1곳뿐임 확인, GitHub Actions `Build Android APK` 성공(최종 커밋 `a563384babbe5b17dba1e83bff173071ff43244f`, 실행 `https://github.com/gyeongseok54-alt/K7-Premier-NAV/actions/runs/51340235432`) 및 `AriaNav-debug-apk` Artifact 생성 확인, Photon·Nominatim·OSRM·FOSSGIS 실호출 응답 파싱 확인, OpenFreeMap Liberty(111개)·CARTO Dark Matter(95개) 레이어 ID 대조.
- **확인 못 함**: SM-P610 또는 에뮬레이터 설치·실행, v1.0.0 시작 크래시의 실제 logcat 재현, 실제 LLM API 호출(키 없음), TTS/SpeechRecognizer 실제 음성, GPS 실주행, MapLibre 타일 렌더링·오프라인 다운로드, Overpass 실호출. 실기기 체크리스트는 `README.md`를 참고하세요.

## 8. v1.2.0 내비게이션 전용 지도 스타일 (`MapStyleStyler.kt`)

- 스타일 로드 콜백(`MainActivity.loadStyle`)에서 `MapStyleStyler.apply(style, night, prefs.navMapStyle)`를 호출합니다.
- **레이어 ID 대조**: OpenFreeMap Liberty(`https://tiles.openfreemap.org/styles/liberty`, 111개 레이어)와 CARTO Dark Matter(`https://basemaps.cartocdn.com/gl/dark-matter-gl-style/style.json`, 95개 레이어) JSON을 2026-12-23에 직접 curl로 받아 레이어 ID를 확인했습니다.
- **다크(기본, 사진/Gen5W 감성)**: 배경 `#0F1623`, 녹지 `#1F3A30`, 수계 `#15324D`, 건물 `#2A3445`/`#2E3A4C`(fill-extrusion 높이는 유지, opacity 0.95), 도로 아스팔트 `#1D2532`~`#2A3344` + 밝은 외곽선 `#2E394B`~`#4A5A72`.
- **주간(밝은 내비 테마, 설정에서 전환)**: 배경 `#EEF1F5`, 녹지 `#DCEBD9`, 수계 `#BBD9F7`, 건물 `#E2E7EE`, 고속도로 `#F59E0B` + 진한 외곽선 `#B45309`, 간선 `#FFE082` + 회색 외곽선 `#9CA8B8`, 보조 `#FFFFFF` + `#CBD5E1`, 이면도로 `#FFFFFF`.
- **한글 지명 우선(`applyKoreanLabels`)**: symbol 레이어의 `text-field`를 `coalesce(get("name:ko"), get("name:ko-Latn"), get("name"))`으로 지정합니다. Liberty의 `label_*`, `highway-name-*`, `water_name_*`, `airport`, `poi_r*`, Dark Matter의 `place_*`, `roadname_*`, `watername_*`, `poi_*` 등 확인된 라벨 레이어에만 적용하며 도로 번호 방패(`highway-shield-*`, `road_shield_us`)와 일방통행 화살표, `housenumber`는 건드리지 않습니다.
- **POI 라벨 정리**: `poi_r1/r7/r20`, `poi_stadium`, `poi_park`는 `setMinZoom(17)`, `poi_transit`·`watername_lake_pois`는 `setMinZoom(16)`.
- **방어**: 모든 `style.getLayer(...)`, `setProperties(...)`, `setMinZoom(...)` 호출을 개별 `try/catch(Throwable)`로 감싸 레이어가 없어도 크래시하지 않습니다.
- **경로선 레이어(v1.2.0)**: 대안 `#8B98A9`(+흰 얇은 외곽선) / 활성 글로우 `#1A73FF`(opacity 0.35, `line-blur`) → 진한 블루 `#0048B5` 외곽 → 바디 `#007BFF` → 시안 코어 `#58C4FF`, 모두 `interpolate(exponential(1.35), zoom, 10/14/17/19 stop)` 두께 보간.

## 9. v1.2.0 과속 단속 카메라 · 어린이 보호구역 · 제한속도 (OSM/Overpass)

| 항목 | Overpass 쿼리 | 비고 |
|---|---|---|
| 안전 지점(경로 bbox) | `node["highway"="speed_camera"]`, `node/way["amenity"="school"]`, `node/way["school"="yes"]`, `way["zone:school"="yes"]`, `node["zone:traffic"="school"]`, `out center tags 150;` | 경로 bounding box를 약 0.006° 확장, 폴리라인 1.5km 이내만 유지 |
| 제한속도(현재 위치 주변 45m) | `way(around:45,lat,lon)["highway"~"motorway|trunk|primary|secondary|tertiary|residential|unclassified|living_street|..."]["maxspeed"]; out tags geom 8;` | 가장 가까운 도로의 `maxspeed`를 km/h로 변환(`mph`는 ×1.609). 없으면 `--` |

- 엔드포인트: `https://overpass-api.de/api/interpreter` → `https://maps.mail.ru/osm/tools/overpass/api/interpreter` → `https://overpass.kumi.systems/api/interpreter` → `https://overpass.private.coffee/api/interpreter` 순차 시도. `User-Agent: AriaNav/1.2 (Android)`, connect 8초/read 12초.
- 경고 조건: 주행 중(모의/실제) 현재 위치에서 450m 이내이면서 진행 방향과의 각도 차 85° 이내(또는 120m 이내). 세션 내 지점별 1회, TTS 키 쿨다운 60초.
- TTS 문구: `"전방 {N}미터 앞 과속 단속 주의 구간입니다."` / `"전방 {N}미터 어린이 보호구역입니다. 서행하세요."` — `GuidanceSpeaker`의 음성 안내 ON/OFF·볼륨 설정을 따르며, `prefs.safetyAlerts`(설정 토글)가 꺼지면 마커·조회·경고·TTS를 모두 멈춥니다.
- 제한속도 갱신은 12초 간격으로 제한합니다.
- **정직 고지**: OSM은 사용자 기여 데이터로 실제 단속 카메라·어린이 보호구역·제한속도와 다를 수 있고 실시간 정보가 아닙니다. 앱 설정 화면과 안내 문구에 이를 명시합니다. 확인 시점(2026-12-23 21:5x)에 Overpass 공개 서버가 502/타임아웃으로 과부하 상태여서, 쿼리 문법은 정상 응답 미러(`maps.mail.ru`)로 확인했고 실패 시 빈 결과/`--`로 안전하게 동작합니다.

## 10. v1.2.0 설정 화면 크래시 수정 (`SettingsActivity`)

- 기존 `activity_settings.xml`은 Material3 전용 `com.google.android.material.materialswitch.MaterialSwitch` 6개를 MaterialComponents 테마에서 인플레이션하고 있었습니다(테마에 Material3 속성이 없어 인플레이션 실패 가능). AppCompat `androidx.appcompat.widget.SwitchCompat`으로 교체했습니다.
- `SettingsActivity.onCreate()`를 단계별 `try/catch(Throwable)`로 격리합니다: 레이아웃 인플레이션 실패 → `recordStartupError` + 토스트 + `finish()`; 저장소/LLM 초기화 실패 → 동일; 창 설정·LLM 스피너·값 표시·리스너·권한 요약·상시 듣기 상태·즐겨찾기·최근 검색·버전 표시는 `safeSetup(label)`로 감싸 한 단계가 실패해도 나머지 화면이 계속 동작합니다.
- 메인 화면의 설정 버튼(`btnSettings`)은 `openSettingsSafely()`로 `try/catch` 후 실패 시 `AriaApplication.recordStartupError` + 토스트로 처리합니다.
- 새 설정 토글: `switchNavStyle`(내비게이션 전용 지도 스타일, 기본 ON), `switchSafetyAlerts`(과속 단속·어린이 보호구역 알림, 기본 ON). 기존 `switchNight`는 “주간 밝은 지도 테마”(기본 OFF = 다크 3D 내비 지도)로 의미가 바뀌어 `prefs.nightMode = !checked`로 저장됩니다.
