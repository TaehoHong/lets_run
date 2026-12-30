# 백엔드 수동 배포

브랜치와 배포 순서는 [배포와 운영](../../docs/03-deployment-rules.md#브랜치와-배포-규칙)을 따른다.

## 배포 전 DB 확인

1.1.0부터 두 프로파일 모두 Flyway 자동 적용과 Hibernate DDL을 끈다. 운영은 `running`, 개발은 `running_dev`를 각자의 계정으로 사용한다. DB를 먼저 백업하고 각 환경별로 승인된 변경만 적용한다. 1.1.0에는 [주간 목표](../src/main/resources/db/migration/V1.18.0__add_weekly_goal.sql)와 [업적·칭호](../src/main/resources/db/migration/V1.19.0__seed_achievements.sql)가 필요하다. V1.19 적용 전 기존 분류·업적·칭호와의 중복을 확인한다. 운영 데이터가 있는 DB에서 실패한 DDL을 그대로 재실행하지 않는다.

[기동 및 상태 검사](../src/main/kotlin/com/example/running/common/HealthyCheckController.kt)는 실제 스키마·계정과 JAR에 든 모든 버전의 성공 이력을 확인한다. 하나라도 빠졌거나 실패 이력이 있으면 기동을 거부한다. 구버전과 호환되는 후속 이행을 위해 추가 성공 이력은 허용한다. 전환 전 Flyway validate로 체크섬을 별도 검증한다.

기존 개발 Blue `9f619e2`는 V1.17.0만 정상으로 보므로 개발 DB 변경 직후 503을 반환한다. DB를 변경할 때 다음 배포를 함께 준비한다. 해당 이미지에서만 기존 경로의 색상과 503 본문을 함께 확인해 교체할 수 있다. 새 컨테이너는 항상 정상 판정을 받아야 한다. 개발 서버에서 기동에 85초가 걸린 사례가 있어 2초 간격으로 최대 75회 대기한다. 전환 실패로 기존 경로를 복원해도 이 버전의 503은 유지될 수 있다.

## 인앱결제

서버는 스토어 인증 자료 등록 여부와 관계없이 [V1.21.0 인앱결제](../src/main/resources/db/migration/V1.21.0__create_in_app_purchase.sql)까지의 성공 이력이 필요하다. 개발 앱 `com.runtaeho.runtaeho.dev`만 App Store와 Google Play에 상품 8개씩 매핑한다. 운영 앱의 매핑은 없다. 서버의 상품 데이터나 Xcode 로컬 설정으로 실제 스토어 상품이 등록되지는 않는다. 두 콘솔의 한국 가격과 유형을 아래 표와 대조한 후 테스트 결제를 진행한다.

| 개발 SKU | 유형 | 한국 가격 | 지급 |
| --- | --- | ---: | --- |
| `star_30` | 소모성 | 3,000원 | 별 30개 |
| `star_120` | 소모성 | 9,900원 | 별 120개 |
| `star_270` | 소모성 | 19,800원 | 별 270개 |
| `star_810` | 소모성 | 54,000원 | 별 810개 |
| `background_han_night` | 비소모성 | 3,000원 | 한강 야경 |
| `ad_removal` | 비소모성 | 3,900원 | 배너 광고 영구 제거 |
| `supporter_pack` | 비소모성 | 9,900원 | 황금 새싹 상의·하의·신발과 배너 광고 영구 제거 |
| `supporter_pack_upgrade` | 비소모성 | 6,000원 | 광고 제거 단품 보유자에게 황금 새싹 의상 3종 추가 |

한 계정에는 일반 팩과 차액 상품 중 한 가지 경로만 제시한다. 충전량은 `product.paid_currency_amount`, 의상과 배경은 `product_item`에서 확인한다. 판매 중단 시 기존 거래의 복원·환불에 필요한 매핑을 보존하고 `is_enabled`를 끈다.

[PaymentProperties](../src/main/kotlin/com/example/running/domain/payment/config/PaymentProperties.kt)의 설정은 서버 외부에서 주입한다. 스토어 인증 파일과 암호화 키를 저장소나 JAR에 넣지 않는다.

- `billing.app-id`는 앱 프로필의 번들 ID·패키지명이다. `develop`은 Apple Sandbox와 Play 테스트 구매, `production`은 운영 거래만 허용한다. 두 환경의 DB와 키를 분리한다.
- `billing.encryption-key`는 전용 32바이트 키의 Base64 값이다. 기존 거래와 미처리 알림을 복호화할 수 있어야 하므로 키 교체 전에 재암호화와 복구를 검증한다.
- `billing.apple` 아래에 `issuer-id`, `key-id`, `signing-key-path`, `root-certificate-paths`(Apple 루트 인증서 경로 목록), 운영용 숫자 `app-apple-id`를 지정한다. `billing.google` 아래에 Android Publisher 서비스 계정의 `credentials-path`, Pub/Sub 푸시의 `audience`, `service-account-email`, `topic`, `subscription`을 지정한다. 토픽과 구독은 프로젝트를 포함한 전체 이름이다.
- 결제 전용 활성화 설정은 없다. 서버는 인증 자료 없이도 기동한다. 기동 시 앱 ID와 암호화 키를 확인하고 Apple·Google SDK로 인증 파일을 읽어 각 스토어의 사용 가능 여부를 판단한다. 파일이 비어 있거나 SDK가 읽을 수 없으면 해당 스토어의 판매 목록·거래 검증·재처리를 제외한다. 원격 권한과 실제 상품 연결은 별도 확인이 필요하다. Google 알림은 수신 시 Pub/Sub 정보도 검사한다. 판매 중단 시에는 `product` 또는 `store_product`의 `is_enabled`를 닫고 승인·복구·환불 경로와 거래 이력을 유지한다. 이미 지급한 SKU를 다른 상품에 다시 연결하지 않는다.

### 개발 결제 인증 파일

Actions는 JAR만 전송한다. 첫 연결 전에 개발 호스트의 `/home/taeho/app-dev/blue-green-deploy.sh`를 [개발 전환 스크립트](blue-green-deploy-develop.sh)와 대조해 갱신한다. 같은 폴더에 `billing/`이 없으면 결제 없이 기동한다. 결제를 연결할 때는 아래 두 디렉터리를 실제 경로로 준비한다. 디렉터리는 0700, 파일은 0600으로 보호하고 컨테이너에서 읽을 수 있게 한다.

- `billing/config/`는 Spring의 `billing` 설정으로 읽는다. 파일 하나에 값 하나를 저장한다. 필수 파일은 `encryption-key`다. 앱 ID는 개발 전환 스크립트에서 `com.runtaeho.runtaeho.dev`로 고정한다.
- `billing/keys/`에는 결제용 개인 키, 인증서, 서비스 계정 파일을 둔다. 컨테이너 안에서는 `/run/runtaeho-billing/`으로 읽는다. 로그인용 키나 스토어 배포용 키를 복사하지 않는다.
- Apple은 `billing/config/`에 `apple.issuer-id`, `apple.key-id`, `apple.signing-key-path`, `apple.root-certificate-paths`를 둔다. 키와 인증서 경로는 컨테이너 기준이며 인증서가 여러 개면 쉼표로 구분한다. Google은 `google.credentials-path`와 알림에 사용할 `google.audience`, `google.service-account-email`, `google.topic`, `google.subscription`을 둔다.

두 디렉터리는 읽기 전용으로 연결한다. 배포 후 개발 앱의 로그인 계정으로 `GET /api/v1/billing/me`를 호출해 판매 대상 SKU를 확인하고, 각 스토어에서 가격을 조회한 뒤 테스트 구매와 지급까지 확인한다.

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
