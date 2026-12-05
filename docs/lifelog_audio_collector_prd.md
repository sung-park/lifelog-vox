# 제품 요구사항 정의서 (PRD): Lifelog Audio Collector (가칭)

## 1. 프로젝트 개요
* **목적:** 개인의 일상 전체를 데이터화(Lifelogging)하기 위해, 스마트폰에서 하루 종일 저전력으로 음성을 수집하고 무음 구간을 제거한 뒤 타임스탬프 메타데이터와 함께 Google Drive로 자동 백업하는 개인용 안드로이드 백그라운드 수집 앱 구축.
* **핵심 가치:**
  1. 별도의 백엔드 서버 구축 없이 **Google Drive**를 스토리지 및 후처리 파이프라인 트리거로 활용.
  2. 실시간 **온디바이스 VAD(음성 활동 감지)**로 무음 구간을 배제하여 저장 용량·배터리 소모·후처리 비용 최소화.
  3. 무음 제거 시 손실되는 실제 시간 맥락을 **JSONL 메타데이터**로 보존하여 후속 STT/화자 분리 및 LLM 분석의 정확도 확보.

---

## 2. 시스템 아키텍처 및 데이터 흐름
```text
[마이크 입력 (내장/블루투스/USB-C)]
       │ (16kHz, 16-bit, Mono PCM)
       ▼
[온디바이스 VAD 엔진 (Silero VAD / WebRTC VAD)]
       ├── 무음 (3~5초 이상 지속) ──▶ 기록 일시정지 (버퍼링 대기)
       └── 발화 감지 ──▶ [Opus/AAC 인코더] ──▶ 로컬 청크 파일 (.ogg / .m4a)
                     └── [메타데이터 로거] ──▶ 세그먼트 매핑 로그 (.jsonl)
                                                       │
                                    (매시 정각 / 누적 발화 기준 로테이션)
                                                       ▼
                                       [WorkManager 백그라운드 워커]
                                                       │ (Wi-Fi / 네트워크 연결 시)
                                                       ▼
                                   [Google Drive API (전용 폴더 업로드)]
                                                       │ (업로드 검증 완료)
                                                       ▼
                                           [로컬 원본 파일 자동 삭제]
```

---

## 3. 상세 기능 요구사항

### 3.1. 오디오 수음 및 하드웨어 라우팅 (`AudioCapture`)
* **오디오 포맷:**
  * 수집 스트림: `16kHz`, `16-bit`, `Mono` PCM (STT 및 VAD 모델 최적 규격).
  * 저장 인코딩: `.ogg` (Opus, 24~32kbps) 또는 `.m4a` (AAC-LC, 32~48kbps)로 압축하여 용량 최소화.
* **외부 마이크 우선 라우팅:**
  * `AudioDeviceCallback`을 등록하여 유선(USB-C 핀 마이크) 또는 블루투스(HFP/BLE Audio) 마이크 연결/해제를 실시간 감지.
  * 외부 마이크 연결 시 내장 마이크에서 외부 입력 소스로 자동 전환하여 스마트폰을 주머니에 넣은 상태에서도 수음 품질 유지.
* **마이크 점유 충돌 및 통화 예외 처리:**
  * 전화 수신/발신 및 타 앱(통화, 카메라 등)의 마이크 점유 시 `AudioRecordingCallback` 및 `TelephonyCallback`으로 상태를 감지해 녹음을 안전하게 일시정지(Pause).
  * 통화 종료 및 점유 해제 감지 즉시 새로운 타임스탬프 세그먼트로 자동 재개(Resume).

### 3.2. 온디바이스 VAD 및 메타데이터 동기화 (`VAD & Metadata`)
* **경량 VAD 적용:**
  * `Silero VAD (ONNX Runtime)` 또는 `WebRTC VAD`를 온디바이스로 구동하여 발화 여부 판별.
  * 말끝 잘림을 방지하기 위해 발화 감지 시점 기준 **직전 0.5초(Pre-roll) 링 버퍼**를 포함하여 기록 시작, 무음 전환 후 **2~3초(Hangover)** 유지 후 일시정지.
* **타임스탬프 매핑 로그 (`.jsonl`):**
  * 무음을 잘라내어 오디오 파일 내 시간(`offset_ms`)과 현실 시각(`wall_clock`)이 어긋나는 문제를 해결하기 위해, 오디오 청크당 1개의 `.jsonl` 파일을 동반 생성.
  * **메타데이터 스키마 예시:**
    ```json
    {"chunk_id": "20261205_14", "segment_seq": 1, "audio_start_ms": 0, "audio_end_ms": 45200, "real_start_iso": "2026-12-05T14:03:12+09:00", "real_end_iso": "2026-12-05T14:03:57+09:00", "mic_source": "BLUETOOTH_SCO"}
    {"chunk_id": "20261205_14", "segment_seq": 2, "audio_start_ms": 45200, "audio_end_ms": 128400, "real_start_iso": "2026-12-05T14:21:05+09:00", "real_end_iso": "2026-12-05T14:22:28+09:00", "mic_source": "BUILTIN_MIC"}
    ```

### 3.3. 파일 로테이션 및 로컬 관리 (`Chunk Rotation`)
* **정각 기준 분할:** 매시 정각(예: `14:00:00`)에 현재 기록 중인 오디오와 `.jsonl` 파일을 닫고 새 청크 파일 생성.
* **용량/길이 상한 안전장치:** 1시간 내 발화가 연속으로 30분 이상 누적될 경우 강제 분할(`_part1`, `_part2`)하여 단일 파일 비대화 방지.
* **발화 없는 시간대 처리:** 1시간 동안 유효 발화가 0초인 경우 빈 오디오 파일을 생성하지 않고 스킵.

### 3.4. Google Drive 연동 및 자동 백업 (`Cloud Sync`)
* **인증 및 권한:**
  * Google Sign-In + Google Drive REST API v3 연동.
  * 보안 및 프라이버시 최소 권한 원칙에 따라 앱이 생성한 폴더 및 파일만 접근 가능한 `drive.file` 스코프 사용.
* **폴더 구조 자동화:**
  * Google Drive 내 루트 폴더 `/Lifelog_Audio/YYYY/MM/DD/` 경로를 자동 생성하여 일자별 정리.
  * 파일명 규칙: `YYYYMMDD_HH.ogg` 및 `YYYYMMDD_HH.jsonl` (쌍으로 업로드).
* **백그라운드 전송 및 로컬 정리:**
  * Android `WorkManager`를 사용하여 청크 파일 마감 즉시 업로드 큐에 등록.
  * 기본 정책: **Wi-Fi 연결 시 자동 업로드** (설정에서 모바일 데이터 허용 토글 제공).
  * Drive API로부터 정상 업로드 완료 응답(HTTP 200 & 파일 크기/체크섬 일치)을 수신한 직후 로컬 기기의 원본 파일을 즉시 삭제하여 스마트폰 저장공간 점유를 0에 가깝게 유지.

### 3.5. 백그라운드 생존성 및 UI (`Stability & UX`)
* **Foreground Service:**
  * Android 14+ 규격에 맞춰 `foregroundServiceType="microphone"`으로 상시 실행.
  * 상단 알림(Notification)에 현재 상태(수음 중 / 무음 대기 중 / 외부 마이크 연결됨 / 업로드 대기 파일 수)와 일시정지·즉시 분할 버튼 제공.
* **절전 모드 예외 가이드:**
  * 삼성 One UI 등 제조사 백그라운드 킬을 방지하기 위해 앱 최초 실행 시 `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` 권한 요청 및 설정 안내 제공.
* **최소화된 단일 화면 UI:**
  * 수집 시작/중지 메인 토글 버튼.
  * 오늘 누적 발화 시간 및 업로드 완료/대기 파일 현황 대시보드.
  * 설정 패널 (Google 계정 연동, VAD 민감도 조절, Wi-Fi 전용 업로드 여부, 마이크 우선순위).

---

## 4. 비기능 요구사항
* **배터리 효율:** 하루 14시간 활성화 기준 전체 배터리 소모량 **10~15% 이내** 목표 (무음 구간 인코딩 중단 및 화면 꺼짐 상태 최적화).
* **오프라인 내결함성:** 네트워크 단절(비행기 모드, 지하철 등) 시 로컬 `Pending_Upload` 큐에 최대 7일치까지 안전하게 보관 후 연결 복구 시 순차 업로드.
* **프라이버시:** 모든 오디오는 제3자 중계 서버를 거치지 않고 기기에서 사용자 개인 Google Drive로 직접 전송(Direct Upload).

---

## 5. 권장 기술 스택 (Android Native)
* **언어 / UI:** Kotlin, Jetpack Compose
* **비동기 / 백그라운드:** Kotlin Coroutines, Flow, Jetpack WorkManager
* **오디오 / VAD:** Android `AudioRecord`, `MediaCodec` (Opus/AAC), ONNX Runtime Mobile (`silero_vad.onnx`)
* **클라우드 연동:** Google Play Services Auth, Google Drive REST API v3 (Retrofit 또는 Google API Client for Java)

---

## 6. 마일스톤 (MVP 개발 단계)
1. **Phase 1 (핵심 수집기):** Foreground Service 기반 `AudioRecord` + Silero VAD 연동 및 `.ogg` + `.jsonl` 로컬 저장 검증.
2. **Phase 2 (예외 및 라우팅):** 블루투스/유선 마이크 자동 전환, 전화 수신 시 일시정지/재개, 정각 파일 로테이션 구현.
3. **Phase 3 (클라우드 동기화):** Google Drive API 연동 (`WorkManager` 기반 업로드 + 로컬 자동 삭제) 및 실사용 배터리/발열 테스트.
```

이 문서를 기반으로 바로 안드로이드 스튜디오 프로젝트를 세팅하시거나, 이후 Google Drive 폴더에 파일이 쌓였을 때 자동으로 돌아가는 **후처리 파이프라인(WhisperX + pyannote + LLM 일간 요약)** 설계까지 확장하실 수 있습니다.

혹시 바로 개발에 착수하실 수 있도록 **Silero VAD + AudioRecord + JSONL 매핑 핵심 코틀린 코드 골격**이나 **Google Drive API 업로드 워커 코드**부터 먼저 뽑아드릴까요?