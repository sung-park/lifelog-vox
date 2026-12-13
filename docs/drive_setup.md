# Google Drive 연동 설정 (Drive setup)

앱은 녹음 chunk를 Drive의 `Lifelog_Audio/YYYY/MM/DD/` 폴더에 자동으로 업로드합니다
(15분 주기 + 앱 시작 시 1회). 업로드에 필요한 OAuth 클라이언트 ID는 저장소에
커밋하지 않고 `local.properties`로 주입합니다.

## 1. Google Cloud 프로젝트 만들기

1. https://console.cloud.google.com/ 에서 프로젝트 생성(또는 기존 것 사용).
2. **APIs & Services → Library**에서 **Google Drive API** 활성화.

## 2. OAuth 동의 화면 설정

1. **APIs & Services → OAuth consent screen**.
2. User Type은 **External**, 앱 이름/이메일 입력.
3. **Scopes**에서 `drive.file`(또는 전체 Drive) 추가 — 앱은 `drive.file` 스코프로
   자신이 만든 파일만 접근합니다.
4. 테스트 단계(testing)면 **Test users**에 연동할 Google 계정을 추가.

## 3. 클라이언트 ID 만들기

1. **APIs & Services → Credentials → Create credentials → OAuth client ID**.
2. Application type은 **Web application**.
3. Authorized redirect URI는 비워도 됩니다(`requestIdToken` 용도라 불필요).
4. 발급된 ID(`....apps.googleusercontent.com`)를 복사.

## 4. 앱에 설정 넣기

프로젝트 루트의 `local.properties`에:

```properties
driveWebClientId=발급받은_ID.apps.googleusercontent.com
```

리빌드하면 됩니다. 이 값은 `R.string.drive_web_client_id`로 주입되어
`DriveAuthManager`가 읽고, 설정 화면의 **Google Drive → 연동** 버튼이
구글 로그인 후 Drive 호출 한 번으로 연결을 확인합니다.

## 동작 요약

- 업로드 단위: `audio_chunks/`의 `.m4a` chunk(10분 단위, 무음 제외).
- 업로드 후: 로컬 파일은 삭제하지 않고 `audio_chunks/uploaded/`로 이동
  (녹음 목록·대기 카운트·저장소 카드에서 자연히 제외됨).
- 업로드 중 크래시: `.uploading` staging 파일로 보호, 다음 패스에서 복구.
- Wi-Fi 전용 설정이 켜져 있으면 Wi-Fi가 아닌 순간엔 업로드하지 않고 나중에 재시도.

## 문제 해결

- 설정 화면에 "Drive 클라이언트 ID가 설정되지 않았습니다" → 4번 단계 확인.
- 연동 후에도 미연결로 보임 → 로그캣 `SettingsViewModel` / `DriveAuthManager` 태그.
- 업로드가 안 됨 → 로그캣 `DriveSyncWorker`; Wi-Fi 전용 스위치와 계정 로그인 상태 확인.