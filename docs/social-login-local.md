# 로컬 소셜 로그인 설정

카카오와 Google은 제공자 SDK에서 받은 토큰을 백엔드와 교환합니다. 앱에는 백엔드 Access/Refresh Token 세션을 저장합니다.

## Google

같은 Google Cloud 프로젝트의 Google Auth Platform에서 OAuth 클라이언트를 두 개 생성합니다.

- Android 클라이언트: 실제 applicationId와 해당 빌드 서명 인증서의 SHA-1을 등록합니다. 현재 applicationId는 `com.dundueni.app`입니다.
- 웹 애플리케이션 클라이언트: Credential Manager에 전달할 서버 클라이언트 ID입니다. Android 클라이언트 ID를 대신 넣으면 안 됩니다.

프론트 프로젝트 최상위의 무시되는 `local.properties`에 추가합니다.

```properties
GOOGLE_WEB_CLIENT_ID=발급받은웹클라이언트ID.apps.googleusercontent.com
```

백엔드 `.env`의 `GOOGLE_CLIENT_IDS`에도 같은 웹 클라이언트 ID를 설정합니다. 클라이언트 보안 비밀번호는 사용하지 않습니다. 프론트는 재빌드하고 백엔드는 환경변수 변경 후 재시작해야 합니다. AWS 배포는 필요하지 않습니다.

Google 버튼은 Credential Manager의 명시적인 Sign in with Google 흐름을 사용합니다. 사용자 취소는 오류나 세션 생성 없이 종료합니다. ID 토큰은 `POST /api/auth/google`의 `idToken`으로 전송하고, 제공자 토큰을 앱 로그나 Intent에 기록하지 않습니다.

실제 계정 테스트는 콘솔 설정과 에뮬레이터의 Google Play 서비스가 필요합니다. 단위 테스트는 토큰 교환 요청, 서비스 세션 파싱과 충돌 응답을 검증하며 실제 계정 인증을 대신하지 않습니다.

공식 안내: https://developer.android.com/identity/sign-in/credential-manager-siwg-implementation
