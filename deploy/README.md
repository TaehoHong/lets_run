# 백엔드 수동 배포

[Actions](https://github.com/TaehoHong/lets_run/actions/workflows/backend.yml)에서 **Run workflow → main**을 선택한다. 기본값은 Gradle 빌드와 테스트만 실행한다. 운영 배포 시 **Deploy the tested main commit to production**을 체크한다.

## production 환경 설정

Settings → Environments → production에서 main만 허용한다. 환경 변수 DEPLOY_HOST, DEPLOY_PORT, DEPLOY_USER, DEPLOY_KNOWN_HOSTS에 서버 주소, 포트, 계정, 검증한 SSH 호스트 키를 등록한다.

아래 값은 Environment secrets에 등록한다. 파일은 인코딩하지 않고 원문을 사용한다.

| Secret | 값 |
| --- | --- |
| DEPLOY_PASSWORD | 서버 SSH 로그인 암호 |
| SUDO_PASSWORD | sudo 암호가 SSH와 다를 때만 등록 |
| GOOGLE_CREDENTIAL_JSON | GoogleCredential.json |
| APPLE_CREDENTIAL_JSON | AppleCredential.json |
| APPLE_OAUTH_PRIVATE_KEY | AppleOAuthPrivateKey.p8 전체 내용과 줄바꿈 |

## 실행 범위

운영 빌드는 로그인 파일을 src/main/resources/credentials에 복원한다. 완성된 JAR에는 비밀값이 포함되므로 공개 아티팩트에 올리지 않는다.

Actions는 JAR 하나만 /home/taeho/app에 SCP로 전송한다. 전송이 끝나면 running-1.0.0.jar로 교체하고 해당 디렉터리에 설치된 blue-green-deploy.sh에 커밋 SHA를 버전 인자로 전달한다. 비대화형 sudo 인증을 위해 같은 Bash에서 스크립트를 실행한다. 실행 로그는 공개 Actions 로그에 출력하지 않고 서버 홈의 안내된 파일에 저장한다.

Dockerfile, 환경 파일, 배포 스크립트는 서버에서 관리한다. 저장소의 스크립트 변경은 서버에 자동 반영되지 않는다. 백업, 컨테이너 교체, 상태 확인, 실패 복구는 설치된 스크립트가 구현한 범위에 따른다. 실패하면 서버 로그와 현재 활성 버전을 확인한다.
