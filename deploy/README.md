# 백엔드 수동 배포

브랜치와 배포 순서는 [배포와 운영](../../docs/03-deployment-rules.md#브랜치와-배포-규칙)을 따른다.

## 배포 전 DB 확인

1.1.0부터 두 프로파일 모두 Flyway 자동 적용과 Hibernate DDL을 끈다. 운영은 `running`, 개발은 `running_dev`를 각자의 계정으로 사용한다. DB를 먼저 백업하고 각 환경별로 승인된 변경만 적용한다. 1.1.0에는 [주간 목표](../src/main/resources/db/migration/V1.18.0__add_weekly_goal.sql)와 [업적·칭호](../src/main/resources/db/migration/V1.19.0__seed_achievements.sql)가 필요하다. V1.19 적용 전 기존 분류·업적·칭호와의 중복을 확인한다. 운영 데이터가 있는 DB에서 실패한 DDL을 그대로 재실행하지 않는다.

[기동 및 상태 검사](../src/main/kotlin/com/example/running/common/HealthyCheckController.kt)는 실제 스키마·계정과 JAR에 든 모든 버전의 성공 이력을 확인한다. 하나라도 빠졌거나 실패 이력이 있으면 기동을 거부한다. 구버전과 호환되는 후속 이행을 위해 추가 성공 이력은 허용한다. 전환 전 Flyway validate로 체크섬을 별도 검증한다.

기존 개발 Blue `9f619e2`는 V1.17.0만 정상으로 보므로 개발 DB 변경 직후 503을 반환한다. DB를 변경할 때 다음 배포를 함께 준비한다. 해당 이미지에서만 기존 경로의 색상과 503 본문을 함께 확인해 교체할 수 있다. 새 컨테이너는 항상 정상 판정을 받아야 한다. 개발 서버에서 기동에 85초가 걸린 사례가 있어 2초 간격으로 최대 75회 대기한다. 전환 실패로 기존 경로를 복원해도 이 버전의 503은 유지될 수 있다.

## develop 전용 배포

`main`을 `develop`에 병합하고 푸시한 뒤 배포한다. 개발은 [backend-develop.yml](../.github/workflows/backend-develop.yml)을 기본 브랜치와 `develop`에 등록한 다음 **Run workflow → develop**을 사용한다. `./deploy/deploy-dev.sh`도 동일한 워크플로를 호출한다. 이 스크립트가 로컬 파일을 전송하지 않는다.

1. GitHub Environment `develop`은 `develop` 브랜치만 허용한다. `DEPLOY_HOST`, `DEPLOY_PORT`, `DEPLOY_USER`, `DEPLOY_KNOWN_HOSTS`와 `DEVELOP_DEPLOY_KEY`를 환경 시크릿에 등록한다. 호스트 키는 `runtaeho-develop` 별칭으로 고정한다. 전용 계정의 공개 키는 `restrict,command="/usr/local/sbin/runtaeho-develop-ssh"`로 [허용 명령](develop-ssh-command.sh)을 강제한다.
2. 호스트 관리자가 `/home/taeho/app-dev`에 Dockerfile, [개발 전환 스크립트](blue-green-deploy-develop.sh)를 `blue-green-deploy.sh`라는 이름으로 설치한다. `network` 파일에는 Docker 네트워크 이름 한 줄을 둔다. `worker/`는 컨테이너가 읽을 수 있어야 한다. 스크립트와 모든 상위 경로는 업로드 계정이 교체할 수 없게 보호한다. 해당 사용자는 고정된 스크립트의 실행 권한만 가지고 Docker 소켓, 운영 파일, 임의 관리자 명령 권한을 갖지 않는다.
3. [환경 변수 예시](../.env.develop.example)로 전용 `.env.develop`을 만들고 권한을 0600으로 제한한다. 개발 DB 사용자 `running_develop`은 `running_dev`에서만 일반 데이터 접근을 허용한다. 승인된 이행을 먼저 완료한다. 일반 기동에서는 Flyway와 Hibernate 자동 변경을 끈다. 운영 JWT 및 Garmin 키를 복제하지 않는다.
   개발 Apple 로그인은 호스트의 `/home/taeho/app-dev/apple/`(0700)에 `AppleCredential.json`과 `AppleOAuthPrivateKey.p8`(각 0600)을 둔다. JSON에 `teamId`, `keyId`, `clientId`(`com.runtaeho.runtaeho.dev`), `privateKeyPath`(`file:/run/runtaeho-apple/AppleOAuthPrivateKey.p8`)를 설정한다. 배포 시 이 디렉터리만 읽기 전용으로 연결한다. 파일을 이미지나 JAR에 넣지 않는다. 서명에 실패하면 새 컨테이너로 전환하지 않는다.
   Google은 `RunTaeho-Backend-Dev` 웹 클라이언트의 `web.client_id`와 `web.client_secret`만 각각 `clientId`, `clientSecret`으로 변환해 `/home/taeho/app-dev/google/GoogleCredential.json`(디렉터리 0700, 파일 0600)에 둔다. `/run/runtaeho-google`에 읽기 전용으로 연결한다. 개발 앱과 서버의 공개 ID를 함께 변경하며 운영 파일은 사용하지 않는다.
4. [개발 사이트](nginx/runtaeho-develop.conf.example)를 `/etc/nginx/sites-available/runtaeho-develop`에 보호한다. [접근 목록](nginx/runtaeho-develop-access.conf.example)은 `/etc/nginx/snippets/runtaeho-develop-access.conf`로 설치하고 승인된 테스트 주소만 추가한다. 기본은 localhost 전용이다. 외부는 12653 HTTPS, 내부는 12652·12654다. 개발 Garmin은 비활성화한다. 인증된 연결 상태 조회를 제외한 Garmin 경로는 프록시에서 차단한다.
5. `./gradlew clean build -PdevelopJar` 후 `python3 deploy/check-develop-jar.py build/libs/app.jar`로 운영 인증 자료 제외와 [검토한 SQL 해시 목록](develop-migrations.sha256)을 검사한다. 새 이력은 적용 대상과 승인 범위를 대조한 뒤에만 목록을 변경한다. Actions가 JAR를 SSH 표준 입력으로 전달한다. 스크립트는 해시 검증 후 전용 이미지로 빌드한다.
6. 최초 Blue 검증 뒤에만 `sites-enabled/default` 링크를 연결한다. 현재 운영 `dev-runtaeho` 링크를 유지한다. 같은 Nginx의 운영 설정 변경·인증서 갱신과 설정 전환 구간이 겹치지 않게 한다. 전환 중 작업자를 일시정지하고 기존 컨테이너 종료 후 새 색상만 활성화한다. reload 결과가 불명확하거나 이전 작업자가 강제 종료되면 두 경로와 큐 상태를 확인하기 전까지 재개하지 않는다.

`DEVELOP_PUSH_TARGETS`에는 별도로 확인한 개발 계정·설치·Expo 토큰 조합만 등록한다. 등록 또는 토큰 교체 뒤 해당 목록을 다시 적용해야 실발송된다. 운영 기기의 등록을 개발로 복제하지 않는다. 개발 파일에는 `GARMIN_ENABLED=false`만 설정하고 Garmin 자격증명과 웹훅 설정은 넣지 않는다. 운영 Garmin은 기존 주소와 키를 유지한다.

`bash deploy/test-develop.sh`와 `bash deploy/test-production.sh`는 임시 파일과 명령 대역을 쓴다. 다음 프록시 검증은 인터넷과 운영 서버에 접속하지 않는다.

```sh
docker run --rm --network none --mount "type=bind,src=$PWD/deploy/nginx,dst=/fixtures,readonly" --entrypoint sh nginx:alpine /fixtures/test-develop.sh
```

## 개발 테스트 계정 로그인

`SPRING_PROFILES_ACTIVE=develop`과 등록된 계정이 모두 필요하다. 운영은 `production` 하나만 설정하고 테스터 계정 목록을 전달하지 않는다.

`htpasswd -nB -C 11 runner-a@example.test`를 실행해 프롬프트에 테스트 비밀번호를 입력한다. 출력의 콜론 뒤 BCrypt 해시를 개발 서버 전용 `RUNTAEHO_TEST_LOGIN_ACCOUNTS` 환경 변수에 JSON으로 등록한다. 이메일은 소문자로 입력한다. 여러 계정의 예시 형식은 `{"runner-a@example.test":"<BCrypt 해시 A>","runner-b@example.test":"<BCrypt 해시 B>"}`다. 셸에서 설정할 때는 JSON 전체를 작은따옴표로 감싸 해시의 `$`를 보존한다. 로컬·개발 앱의 `이메일로 로그인`에서 등록한 이메일과 비밀번호를 입력하면 된다.

첫 로그인은 기존 `SELF` 계정 타입으로 회원을 생성하고 기본 아바타·포인트·약관을 초기화한다. 같은 이메일로 다시 로그인하면 같은 회원으로 연결되며 같은 이메일의 OAuth 계정은 별도 회원이다. 등록을 제거한 이메일은 서버 재시작 이후 새 이메일 로그인에서 거절된다.

## GitHub에서 운영 배포

[운영 전환 스크립트](blue-green-deploy.sh)를 서버에 `/home/taeho/app/blue-green-deploy-production.sh`로 설치한다. 새 컨테이너에만 `--env-file` 뒤에서 `SPRING_PROFILES_ACTIVE=production`을 지정한다. 기존 MCP 설정과 운영 인증 파일을 유지한다. 1.0.0의 기존 스크립트와 환경 파일은 복구용으로 보존한다.

[Actions](https://github.com/TaehoHong/lets_run/actions/workflows/backend.yml)에서 **Run workflow → `release/<버전>`** 을 선택한다. **Run workflow를 누르면 운영 배포가 시작된다.** `main`과 다른 이름의 브랜치에서는 실행되지 않는다. Gradle 빌드와 테스트가 성공하면 JAR을 전송한다. push만으로는 실행되지 않는다.

선택한 브랜치에 들어 있는 워크플로가 실행된다. 브랜치 버전은 Gradle 버전과 일치해야 한다. 기존 운영 커밋을 보관한 `release/1.0.0`은 `main`만 허용하는 이전 워크플로라서 그 브랜치를 선택해 되돌릴 수 없다. 필요하면 서버의 이전 JAR로 복구한다.

## production 환경 설정

Settings → Environments → production의 허용 브랜치에 `release/*`만 등록한다. 환경 변수 DEPLOY_HOST, DEPLOY_PORT, DEPLOY_USER, DEPLOY_KNOWN_HOSTS에 서버 주소, 포트, 계정, 검증한 SSH 호스트 키를 등록한다.

아래 값은 Environment secrets에 등록한다. 파일은 인코딩하지 않고 원문을 사용한다.

| Secret | 값 |
| --- | --- |
| DEPLOY_PASSWORD | 서버 SSH 로그인과 sudo에 공통으로 사용하는 암호 |
| GOOGLE_CREDENTIAL_JSON | GoogleCredential.json |
| APPLE_CREDENTIAL_JSON | AppleCredential.json |
| APPLE_OAUTH_PRIVATE_KEY | AppleOAuthPrivateKey.p8 전체 내용과 줄바꿈 |

## 서버 인증

SSH 계정에 기존 배포 스크립트를 sudo로 실행할 권한이 있어야 한다. SSH 로그인과 sudo 암호가 같고 터미널 없이 sudo -S 인증이 가능한 서버를 전제로 한다. Actions는 DEPLOY_PASSWORD를 SSH 표준 입력으로 전달한다. 별도 sudo 시크릿이나 NOPASSWD 설정은 필요하지 않다.

배포 스크립트 전체가 root로 실행된다. 서버에서 스크립트와 상위 디렉터리를 수정할 수 있는 계정, GitHub의 `release/*`와 production 환경에 접근할 수 있는 계정을 제한한다.

## 실행 범위

운영 빌드는 로그인 파일을 src/main/resources/credentials에 복원한다. 완성된 JAR에는 비밀값이 포함되므로 공개 아티팩트에 올리지 않는다.

Actions는 JAR 하나를 /home/taeho/app에 SCP로 전송한다. 업로드가 완료되면 임시 파일을 `app.jar`로 이동하고 SSH로 `blue-green-deploy-production.sh`를 실행한다. 버전 인자는 실행 대상 커밋 SHA다. 과거 실행을 다시 실행하면 해당 커밋이 배포되므로 최신 배포는 새로 시작한다.

서버 출력은 공개 로그 노출을 막기 위해 서버 홈의 deploy-<GitHub 실행 ID>.log에 남긴다. Dockerfile, 환경 파일, 배포 스크립트, 상태 확인과 복구는 서버에서 관리한다. 저장소의 스크립트 변경은 서버에 자동 반영되지 않는다.

## 전환 실패 후 재시도

서버의 실제 스크립트와 [참고본](blue-green-deploy.sh)을 대조한다. 참고본은 Nginx 재적용 명령이 실패하면 파일의 이전 포트를 복원하고 두 컨테이너를 남긴다. 재시도 전 로컬 HTTPS 12643의 `/active-type` 응답이 설정 파일의 모든 서비스 포트와 일치하는지 확인한다. blue는 12642, green은 12644다. 응답이 없거나 서로 다르면 배포를 중단하고 실행 중인 서비스와 설정부터 대조한다.

## 알림 복구 전 확인

알림 작업자를 중지하고 이전 서버로 복귀하는 경우 알림 테이블을 유지할 수 있다. [알림 전체 제거 SQL](rollback-notifications.sql)은 V1.6.0에서 추가한 스키마를 수동으로 제거하는 용도다. 회귀 테스트의 대상은 도감이 없는 V1.11.0 부분 스키마다. ticket 시각만 되돌리는 [별도 절차](rollback-notification-ticket-time.sql)와 구분한다.

**V1.13.0 이상에서는 전체 제거 SQL을 실행하지 않는다.** 도감의 item_translation이 공용 language 테이블을 참조한다. 앞선 삭제는 이미 확정되므로 마지막 단계의 외래키 오류로 되돌릴 수 없다.

이전 버전에서도 첫 삭제 전에 실제 Flyway 버전, 대상 테이블과 열, information_schema.KEY_COLUMN_USAGE의 참조 관계와 복원 가능한 백업을 확인한다. 제거 대상 밖의 참조가 남거나, 일부만 적용됐거나, 버전과 의존성을 확인할 수 없으면 중단한다. 데이터 삭제에는 별도 승인이 필요하다.

대상 DB를 선택하고 `SELECT DATABASE()`로 이름을 확인한다. 아래 조회 결과가 한 행이라도 있으면 첫 삭제 전에 중단한다. 결과가 비어도 조회 계정의 메타데이터 접근 범위와 위의 버전·백업 조건을 확인해야 한다.

```sql
WITH targets AS (
    SELECT 'notification_push' AS name UNION ALL SELECT 'notification_translation'
    UNION ALL SELECT 'notification' UNION ALL SELECT 'notice_translation'
    UNION ALL SELECT 'notice' UNION ALL SELECT 'user_device'
    UNION ALL SELECT 'user_running_reminder_state' UNION ALL SELECT 'user_notification_configuration'
    UNION ALL SELECT 'language'
)
SELECT TABLE_SCHEMA, TABLE_NAME, COLUMN_NAME, CONSTRAINT_NAME, REFERENCED_TABLE_NAME
FROM information_schema.KEY_COLUMN_USAGE
WHERE REFERENCED_TABLE_SCHEMA = DATABASE()
  AND (REFERENCED_TABLE_NAME IN (SELECT name FROM targets)
       OR (REFERENCED_TABLE_NAME = 'user_configuration' AND REFERENCED_COLUMN_NAME = 'language_id'))
  AND NOT (TABLE_SCHEMA = DATABASE() AND (
       TABLE_NAME IN (SELECT name FROM targets)
       OR (TABLE_NAME = 'user_configuration' AND COLUMN_NAME = 'language_id'
           AND CONSTRAINT_NAME = 'fk__user_configuration__language'
           AND REFERENCED_TABLE_NAME = 'language')
  ));
```
