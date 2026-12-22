# 백엔드 수동 배포

## 로컬에서 개발 서버에 배포

백엔드 저장소에서 `./deploy/deploy-dev.sh`를 실행한다. JDK 17로 Gradle 테스트를 통과한 뒤 JAR를 빌드하고 개발 서버에 SCP로 전송한다. 서버에서 체크섬을 확인하고 이전 JAR를 백업한 뒤 설치된 `blue-green-deploy.sh`로 전환한다. 로그인 리소스는 기존 로컬 `src/main/resources/credentials/`와 서버 환경을 사용한다.

기본 SSH 대상은 `taeho@192.168.0.139`, 포트는 `300`이다. 등록된 SSH 호스트 키와 배포 계정의 sudo 권한을 사용한다. 다른 개발 주소가 필요하면 `RUNTAEHO_DEV_SSH_TARGET`, `RUNTAEHO_DEV_SSH_PORT`를 지정한다. 기존 SSH 연결을 재사용할 때는 `RUNTAEHO_DEV_SSH_SOCKET`을 지정한다.

## 로컬·개발 테스트 계정 로그인

테스트 서버에서 `SPRING_PROFILES_ACTIVE=dev,test-login`을 설정한다. 로컬에서 기본 설정을 사용하면 `local,test-login`을 지정한다. `prod` 또는 `production`이 활성화된 서버에서는 경로를 등록하지 않는다.

`htpasswd -nB -C 11 runner-a@example.test`를 실행해 프롬프트에 테스트 비밀번호를 입력한다. 출력의 콜론 뒤 BCrypt 해시를 개발 서버 전용 `RUNTAEHO_TEST_LOGIN_ACCOUNTS` 환경 변수에 JSON으로 등록한다. 이메일은 소문자로 입력한다. 여러 계정의 예시 형식은 `{"runner-a@example.test":"<BCrypt 해시 A>","runner-b@example.test":"<BCrypt 해시 B>"}`다. 셸에서 설정할 때는 JSON 전체를 작은따옴표로 감싸 해시의 `$`를 보존한다. 로컬·개발 앱의 `이메일로 로그인`에서 등록한 이메일과 비밀번호를 입력하면 된다.

첫 로그인은 기존 `SELF` 계정 타입으로 회원을 생성하고 기본 아바타·포인트·약관을 초기화한다. 같은 이메일로 다시 로그인하면 같은 회원으로 연결되며 같은 이메일의 OAuth 계정은 별도 회원이다. 등록을 제거한 이메일은 서버 재시작 이후 새 이메일 로그인에서 거절된다.

## GitHub에서 운영 배포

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
