# 백엔드 수동 배포

[Actions](https://github.com/TaehoHong/lets_run/actions/workflows/backend.yml)에서 **Run workflow → main**을 선택한다. **Run workflow를 누르면 운영 배포가 시작된다.** Gradle 빌드와 테스트가 성공하면 JAR을 전송한다. push만으로는 실행되지 않는다.

## production 환경 설정

Settings → Environments → production에서 main만 허용한다. 환경 변수 DEPLOY_HOST, DEPLOY_PORT, DEPLOY_USER, DEPLOY_KNOWN_HOSTS에 서버 주소, 포트, 계정, 검증한 SSH 호스트 키를 등록한다.

아래 값은 Environment secrets에 등록한다. 파일은 인코딩하지 않고 원문을 사용한다.

| Secret | 값 |
| --- | --- |
| DEPLOY_PASSWORD | 서버 SSH 로그인과 sudo에 공통으로 사용하는 암호 |
| GOOGLE_CREDENTIAL_JSON | GoogleCredential.json |
| APPLE_CREDENTIAL_JSON | AppleCredential.json |
| APPLE_OAUTH_PRIVATE_KEY | AppleOAuthPrivateKey.p8 전체 내용과 줄바꿈 |

## 서버 인증

SSH 계정에 기존 배포 스크립트를 sudo로 실행할 권한이 있어야 한다. SSH 로그인과 sudo 암호가 같고 터미널 없이 sudo -S 인증이 가능한 서버를 전제로 한다. Actions는 DEPLOY_PASSWORD를 SSH 표준 입력으로 전달한다. 별도 sudo 시크릿이나 NOPASSWD 설정은 필요하지 않다.

배포 스크립트 전체가 root로 실행된다. 서버에서 스크립트와 상위 디렉터리를 수정할 수 있는 계정, GitHub main 및 production 환경에 접근할 수 있는 계정을 제한한다.

## 실행 범위

운영 빌드는 로그인 파일을 src/main/resources/credentials에 복원한다. 완성된 JAR에는 비밀값이 포함되므로 공개 아티팩트에 올리지 않는다.

Actions는 JAR 하나를 /home/taeho/app에 SCP로 전송한다. 업로드가 완료되면 임시 파일을 running-1.0.0.jar로 교체하고 SSH로 기존 blue-green-deploy.sh를 실행한다. 버전 인자는 실행 대상 커밋 SHA다. 과거 실행을 다시 실행하면 해당 커밋이 배포되므로 최신 배포는 새로 시작한다.

서버 출력은 공개 로그 노출을 막기 위해 서버 홈의 deploy-<GitHub 실행 ID>.log에 남긴다. Dockerfile, 환경 파일, 배포 스크립트, 상태 확인과 복구는 서버에서 관리한다. 저장소의 스크립트 변경은 서버에 자동 반영되지 않는다.
