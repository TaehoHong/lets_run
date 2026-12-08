# 백엔드 수동 배포

[Actions](https://github.com/TaehoHong/lets_run/actions/workflows/backend.yml)에서 **Backend build and deploy → Run workflow → main**을 선택한다. 기본값은 빌드와 테스트만 수행한다. 운영 배포는 **Deploy the tested main commit to production**을 체크한다. push로는 실행되지 않는다. 재실행 시 main이 이동했다면 새 실행을 시작한다.

## 최초 설정

Settings → Environments → production에서 배포 브랜치를 main 하나로 제한한다. 공개 저장소이므로 워크플로와 main 쓰기 권한을 관리한다. 배포 계정은 Docker와 Nginx 관리 권한을 가지므로 암호를 로그·이슈·일반 변수에 넣지 않는다.

| Environment secret | 값 |
| --- | --- |
| DEPLOY_PASSWORD | 서버 SSH 계정 암호. 개인 키의 잠금 암호와 구분한다. |
| SUDO_PASSWORD | sudo 암호가 SSH와 다를 때만 등록한다. |

환경 변수 DEPLOY_HOST, DEPLOY_PORT, DEPLOY_USER, DEPLOY_KNOWN_HOSTS에는 각각 주소, 포트, 계정, 별도로 검증한 OpenSSH known_hosts 한 줄을 등록한다. 비표준 포트는 `[host]:port ssh-ed25519 공개키` 형식이다. 호스트 키 변경 시 서버에서 지문을 확인한 후 교체한다.

GitHub 호스팅 러너가 서버 SSH 포트에 접근 가능해야 한다. 서버에는 비밀번호 SSH, 비대화형 sudo -S, Python 3, flock, Docker, Nginx, 기존 /home/taeho/app/.env 및 실행 중인 blue 또는 green 컨테이너가 필요하다. 보안 설정을 완화하지 말고 접속이 차단되면 승인된 배포 경로를 사용한다.

## 전환과 복구

- JDK 17 빌드와 테스트를 통과한 JAR만 전송한다. 환경 의존 테스트는 별도 실행한다. DB 변경이 있는 릴리스는 먼저 마이그레이션과 구버전 호환성을 검토한다.
- 서버에서 활성 JAR의 Apple·Google 로그인 파일 세 개를 새 JAR에 복사한다. 키 교체는 별도 작업이다. 재료가 없으면 전환 전에 중단한다. 로그인 파일이나 완성 JAR을 Actions에 게시하지 않는다.
- 서버에 표시된 release 디렉터리의 previous에 활성 JAR, 이미지 식별자, Dockerfile, Nginx 설정을 보존한다. 해당 디렉터리는 비밀 자료로 취급하고 복구 보존 기간과 디스크 여유에 따라 관리한다.
- 새 컨테이너의 JAR 해시, 상태, 색상, 익명 약관 요청 401을 확인한다. Nginx 전환 검증 실패 시 이전 포트 복귀를 시도한다. 전환 중 실행을 취소하지 않는다.
- 마지막 외부 검증은 기존 컨테이너 종료 후 실행된다. 이 단계가 실패하면 자동 복귀하지 않으므로 공개 /active-type과 서버 설정, 컨테이너를 대조한다.
- 이전 버전 복귀가 필요하면 DB·앱 호환성을 먼저 확인한다. 서버에서 previous의 JAR과 Dockerfile을 /home/taeho/app에 복원하고 해당 release 디렉터리의 blue-green-deploy.sh를 새 rollback 태그로 실행한다. 외부 /healthy-check, /active-type, 약관 API를 재검증한다. DB는 이 절차로 복원되지 않는다.
