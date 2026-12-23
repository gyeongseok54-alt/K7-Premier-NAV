# ARIA NAV — API·권한·오프라인·AI 확장 참고 문서

이 문서는 `com.example.arianav` 1.0.0 구현에서 실제로 호출하는 공개 API, 필요한 권한, 오프라인 지도 동작 범위, 그리고 향후 AI API를 붙이는 방법을 정리합니다. 2026-12-23 기준으로 이 환경에서 curl HTTP 200을 확인한 URL도 함께 표시했습니다.

## 1. 지도 스타일 (MapLibre GL Android 11.8.0)

| 용도 | URL | 확인 |
|---|---|---|
| 주간 기본 | `https://tiles.openfreemap.org/styles/liberty` | curl HTTP 200 |
| 밝은 대안(미사용) | `https://tiles.openfreemap.org/styles/bright` | curl HTTP 200 |
| 야간 | `https://basemaps.cartocdn.com/gl/dark-matter-gl-style/style.json` | curl HTTP 200 |

- 기존 `https://demotiles.maplibre.org/style.json`은 제거했습니다. 이 스타일은 저줌 세계 윤곽선용이라 서울 zoom 12~15에서 도로·건물·지명이 없는 단색 배경만 보입니다.
- 야간 스타일은 CARTO Dark Matter이며, 저작권 표시는 MapLibre attribution UI에 포함됩니다. OpenFreeMap/CARTO/OpenStreetMap 약관을 상용 배포 전에 확인하세요.
- 로딩 상태는 `MapView` 위 오버레이 배너로, 오류는 `MapView.addOnDidFailLoadingMapListener`로 받아 재시도 버튼을 보여줍니다.
- 앱은 `INTERNET`, `ACCESS_NETWORK_STATE` 권한을 사용합니다.

## 2. 검색·주변·경로 엔드포인트

| 기능 | 엔드포인트/요청 | 구현 조건 |
|---|---|---|
| 전국 자동완성 | `GET https://photon.komoot.io/api/?q={query}&lang=default&limit=10&bbox=124.5,33.0,132.0,38.7&lat={lat}&lon={lon}` | 한국 bbox·위치 편향, 현재 위치 없으면 편향 생략. 클라이언트에서 한국 좌표(대략 lat 32~39.5, lon 124~133)와 `KR`만 남김 |
| 주소 보조 | `GET https://nominatim.openstreetmap.org/search?q={query}&format=json&countrycodes=kr&accept-language=ko&addressdetails=1&limit=5` | `User-Agent: AriaNav/1.0 (Android navigation app)` 설정. Photon 결과가 4개 미만일 때 보조 호출 |
| 주변 장소 | `POST https://overpass-api.de/api/interpreter` `data=[out:json][timeout:20];(node["amenity"="fuel"](around:4000,lat,lon);way[...];);out center tags 35;` | 카테고리 `fuel/parking/restaurant/cafe/convenience`, 현재 위치(없으면 지도 중심) 반경 4km, 직선거리순. 실패 시 Photon으로 대체 |
| 실제 도로 경로 | `GET https://router.project-osrm.org/route/v1/driving/{lon1},{lat1};{lon2},{lat2}?overview=full&geometries=geojson&steps=true&alternatives=true` | GeoJSON 실제 도로 폴리라인 + `legs[].steps[]` 파싱, 최대 3개 경로 |
| 역지오코딩(음성 위치) | `GET https://photon.komoot.io/reverse?lat={lat}&lon={lon}&lang=default` | “현재 위치 알려줘”에서 지명 표시. 실패하면 좌표를 말함 |

### 호출 예절·제약

- 검색 입력은 280ms 디바운스 후 호출하며, 새 입력이 들어오면 이전 코루틴을 취소합니다.
- Photon·Nominatim·Overpass는 공개 커뮤니티 서비스입니다. Nominatim은 초당 1회 수준, Overpass는 대량 호출을 피해야 합니다. 상용 배포 시 자체 호스팅 또는 계약 API로 바꾸세요.
- OSRM `router.project-osrm.org`는 데모 서버로 SLA가 없고 실시간 교통을 반영하지 않습니다. 다수 사용자 동시 호출·수백 km 장거리 경로에서 느려지거나 제한될 수 있습니다.
- 초성 검색(`ㄱㄴㅇ`)은 외부 API에 보내지 않고 로컬 즐겨찾기·최근 목적지(좌표가 있는 항목)·11개 주요 거점(서울역, 강남역, 여의도역, 판교역, 수원역, 인천국제공항, 부산역, 대전역, 동대구역, 광주송정역, 제주국제공항)만 검색합니다.
- 경로 이탈 판정은 `GeoMath.projectToPolyline`의 최단거리 > 60m, 자동 재탐색은 15초 쿨다운. OSRM 재요청 실패 시 기존 경로 유지 안내.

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

## 5. AI API 확장 방법 (현재 미연결)

현재 `AriaAssistant`는 `SpeechRecognizer` 결과를 `AriaCommandParser`(규칙 기반)에 넣어 13종 명령으로 분류합니다. LLM을 붙일 때는 다음 구조를 권장합니다.

1. **클라이언트에 API 키를 넣지 마세요.** APK는 디컴파일 가능하므로 OpenAI/Google/Anthropic 키를 BuildConfig·리소스에 넣으면 유출됩니다. 자체 백엔드(Cloudflare Worker, Firebase Functions, 작은 Node/FastAPI 서버)를 두고 앱은 그 프록시만 호출합니다.
2. `VoiceCommand` 스키마에 맞춘 JSON 출력을 요청합니다.
   ```json
   {
     "intent": "nearby|destination|home|work|start_nav|stop_nav|zoom_in|zoom_out|set_3d|set_2d|start_sim|stop_sim|where_am_i|unknown",
     "query": "강남역",
     "category": "fuel|parking|restaurant|cafe|convenience|null"
   }
   ```
3. `AriaCommandParser.parse()`가 `Unknown`을 반환할 때만 프록시에 전송하고, 응답 JSON을 `VoiceCommand`로 변환합니다. 또는 “현재 상황(속도·남은 거리·다음 회전)을 1문장으로 요약” 같은 자유 질의에만 LLM을 사용해 기존 내비게이션 로직을 덮어쓰지 않게 합니다.
4. 프록시에서 한국어 응답 길이를 1~2문장으로 제한하고, 위치 좌표·연락처 등 불필요한 개인정보를 프롬프트에 넣지 않습니다. 요청 타임아웃(예: 4초)과 실패 시 규칙 파서/기본 TTS로 폴백합니다.
5. 프로바이더 예시(프록시 서버에서만 키 사용): OpenAI Responses API, Google Gemini API, Anthropic Messages API. 프로토콜·요금·지역 지원은 별도 확인이 필요하며, 현재 앱에는 어떤 LLM 요청 코드도 포함되어 있지 않습니다.

## 6. 이 환경에서 실제로 확인한 것 / 못 한 것

- **확인함**: Gradle `assembleDebug` 실제 성공, `app-debug.apk` 생성, `aapt2 dump badging` 패키지/버전/SDK, `lintDebug` 오류 0건, 위 지도·Photon·Nominatim·OSRM URL의 HTTP 200.
- **확인 못 함**: SM-P610 또는 에뮬레이터 설치·실행, MapLibre 타일 렌더링, 오프라인 다운로드 완료, TTS/SpeechRecognizer 실제 음성, GPS 실주행, Overpass 실호출 응답 파싱 결과. 실기기 체크리스트는 `README.md`를 참고하세요.
