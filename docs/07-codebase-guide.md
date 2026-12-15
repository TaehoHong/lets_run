# 07. 백엔드 코드 가이드

## 읽기와 근거 확인

[백엔드 계약](../AGENTS.md)과 아래 소유 경로를 읽는다. 각 행의 소유·대표 구현·검증 경로를 근거로 소유 Git 저장소의 변경을 확인하고 직접 호출 관계로 이어서 탐색한다.

## Module Map

| 영역 | 소유 경로·진입점 | 대표 구현/심볼 | 관련 검증 근거 | 연결/책임 |
| --- | --- | --- | --- | --- |
| 앱·공통 실행 | [RunningApplication](../src/main/kotlin/com/example/running/RunningApplication.kt) / [config/](../src/main/kotlin/com/example/running/config) / [common/](../src/main/kotlin/com/example/running/common) | [HealthyCheckController](../src/main/kotlin/com/example/running/common/HealthyCheckController.kt) | [상태 확인 테스트](../src/test/kotlin/com/example/running/common/HealthyCheckControllerTest.kt) | Spring 실행·상태 확인·공통 처리 |
| 인증·계정·약관 | [auth/](../src/main/kotlin/com/example/running/domain/auth) / [user/](../src/main/kotlin/com/example/running/domain/user) / [term/](../src/main/kotlin/com/example/running/domain/term) / [security/](../src/main/kotlin/com/example/running/security) | [authenticateWithUser](../src/main/kotlin/com/example/running/helper/AuthenticationHelper.kt) | [user 테스트](../src/test/kotlin/com/example/running/domain/user) | OAuth/JWT·사용자·약관·접근 경계 |
| 기록·수락·통계 | [running/](../src/main/kotlin/com/example/running/domain/running) / [activity/](../src/main/kotlin/com/example/running/domain/activity) | [RunningAcceptanceService.accept](../src/main/kotlin/com/example/running/domain/running/service/RunningAcceptanceService.kt) | [running service 테스트](../src/test/kotlin/com/example/running/domain/running/service) | 기록 소유자·검증·중복·보상·집계 |
| 워치 완료 진입 | [CompletedRunningController](../src/main/kotlin/com/example/running/domain/running/controller/CompletedRunningController.kt) | [CompletedRunningService.complete](../src/main/kotlin/com/example/running/domain/running/service/CompletedRunningService.kt) | [완료 기록 테스트](../src/test/kotlin/com/example/running/domain/running/service/CompletedRunningServiceTest.kt) | 폰 중계 완료 기록의 수락 경로 |
| 포인트·아바타 | [point/](../src/main/kotlin/com/example/running/domain/point) / [avatar/](../src/main/kotlin/com/example/running/domain/avatar) | [ItemPurchaseService.purchase](../src/main/kotlin/com/example/running/domain/avatar/service/ItemPurchaseService.kt), [ItemCatalogController](../src/main/kotlin/com/example/running/domain/avatar/controller/ItemCatalogController.kt) | [point 테스트](../src/test/kotlin/com/example/running/domain/point), [아바타 테스트](../src/test/kotlin/com/example/running/domain/avatar) | 재화 이력·아이템/구매·착장·도감 |
| 리그·게임 도메인 | [league/](../src/main/kotlin/com/example/running/domain/league) / [achievement/](../src/main/kotlin/com/example/running/domain/achievement) | [LeagueService](../src/main/kotlin/com/example/running/domain/league/service/LeagueService.kt) | [league 테스트](../src/test/kotlin/com/example/running/domain/league) | 리그·참가·시즌·관련 게임 도메인 |
| 신발 | [shoe/](../src/main/kotlin/com/example/running/domain/shoe) | [ShoeService](../src/main/kotlin/com/example/running/domain/shoe/service/ShoeService.kt) | [신발 테스트](../src/test/kotlin/com/example/running/domain/shoe/service/ShoeServiceActiveMainTest.kt) | 소유 신발과 기록 거리 연결 |
| Garmin | [garmin/](../src/main/kotlin/com/example/running/domain/garmin) | [GarminConnectionService](../src/main/kotlin/com/example/running/domain/garmin/service/GarminConnectionService.kt) | [garmin 테스트](../src/test/kotlin/com/example/running/domain/garmin) | OAuth·API·webhook·inbox·예약 작업 |
| 알림 | [notification/](../src/main/kotlin/com/example/running/domain/notification) | [NotificationService](../src/main/kotlin/com/example/running/domain/notification/service/NotificationService.kt) / [NotificationPushWorker.process](../src/main/kotlin/com/example/running/domain/notification/service/NotificationPushWorker.kt) | [notification 테스트](../src/test/kotlin/com/example/running/domain/notification) | 예약·집합 SQL·Expo 배치 발송·수명주기 |
| 문의 | [inquiry/](../src/main/kotlin/com/example/running/domain/inquiry) | [InquiryService.create](../src/main/kotlin/com/example/running/domain/inquiry/service/InquiryService.kt) | [문의 진입/DTO 근거](../src/main/kotlin/com/example/running/domain/inquiry/controller) | 고객 문의 접수·번호·저장 |
| 앱 버전 | [app/](../src/main/kotlin/com/example/running/domain/app) | [AppVersionService](../src/main/kotlin/com/example/running/domain/app/service/AppVersionService.kt) | [버전 진입 근거](../src/main/kotlin/com/example/running/domain/app/controller/AppController.kt) | 클라이언트 버전과 업데이트 연결 |
| 공통 엔티티·오류 | [domain/common/](../src/main/kotlin/com/example/running/domain/common) / [exception/](../src/main/kotlin/com/example/running/exception) / [helper/](../src/main/kotlin/com/example/running/helper) | [ControllerAdvice](../src/main/kotlin/com/example/running/exception/ControllerAdvice.kt) | [HTTP 오류 경로 테스트](../src/test/kotlin/com/example/running/domain/running/controller) | 공통 타입·오류 응답·인증 helper |

## Shared Capability Catalog

| 공유 기능 | 소유 구현/원본 | 사용·경계 |
| --- | --- | --- |
| 인증 사용자 | [authenticateWithUser](../src/main/kotlin/com/example/running/helper/AuthenticationHelper.kt) / [SecurityConfig](../src/main/kotlin/com/example/running/security/SecurityConfig.kt) / [TokenService](../src/main/kotlin/com/example/running/security/service/TokenService.kt) | 도메인 controller와 인증 경계 |
| 로그인 수단 해제 | [UserAccountService.hardDelete](../src/main/kotlin/com/example/running/domain/user/service/UserAccountService.kt) / [UserRepository](../src/main/kotlin/com/example/running/domain/user/repository/UserRepository.kt) / [UserAccountRepository](../src/main/kotlin/com/example/running/domain/user/repository/UserAccountRepository.kt) | 사용자 행과 소유 계정을 같은 트랜잭션의 잠금 조회로 읽고, 활성(`isEnabled && !isDeleted`) 로그인 수단을 최소 하나 보존한다. 마지막 계정 해제는 HTTP 400과 `LAST_ACCOUNT_CANNOT_DISCONNECT` 코드로 거부한다. |
| 공통 오류 | [ApiException](../src/main/kotlin/com/example/running/exception/ApiException.kt) / [ControllerAdvice](../src/main/kotlin/com/example/running/exception/ControllerAdvice.kt) / [RunningValidationException](../src/main/kotlin/com/example/running/exception/RunningValidationException.kt) | 기존 API 오류 형태와 도메인 검증 |
| 기록 검증·수락 | [RunningValidationService](../src/main/kotlin/com/example/running/domain/running/service/RunningValidationService.kt) / [RunningAcceptanceService](../src/main/kotlin/com/example/running/domain/running/service/RunningAcceptanceService.kt) / [CompletedRunningService](../src/main/kotlin/com/example/running/domain/running/service/CompletedRunningService.kt) | 기록 진입 경로의 검증·소유권·수락·보상 |
| 구간 센서 원본 | [CompletedRunningRequest](../src/main/kotlin/com/example/running/domain/running/controller/dto/CompletedRunningRequest.kt) / [CompletedRunningService](../src/main/kotlin/com/example/running/domain/running/service/CompletedRunningService.kt) / [GarminActivityMapper](../src/main/kotlin/com/example/running/domain/garmin/service/GarminActivityMapper.kt) / [RunningImportService](../src/main/kotlin/com/example/running/domain/running/service/RunningImportService.kt) | 완료 요청의 optional items는 합계·순서·범위 검증 뒤 기존 item 저장 owner에 전달하고 전역 GPS는 한 번 순회해 분배한다. 기존 요청은 수락하되 구간 센서에 전체 평균을 복제하지 않는다. Garmin은 누적 거리·활동 시간과 개별 심박/stepsPerMinute로 구간을 만들며 상세가 없으면 구간 센서는0이다. Health/Garmin import는 최대10000 items·총100000 GPS를 허용한다. DB 스키마 변경은 없다. |
| Garmin 원본 교정 | [RunningImportService.importGarmin](../src/main/kotlin/com/example/running/domain/running/service/RunningImportService.kt) / [GarminRunningImportTest](../src/test/kotlin/com/example/running/domain/garmin/service/GarminRunningImportTest.kt) | 직접 Garmin identity가 아직 없을 때 동일 사용자·동일 원본 시작 시각의 수락된 Garmin Health Connect 기록이 한 건이면 기존 ID를 Garmin identity로 전환해 거리·경로를 갱신한다. 출처 metadata를 우선하고, 없는 레거시 기록만 Garmin Health Connect external ID 접두어로 확인한다. 신발 연결·지급 포인트·리그 스냅샷은 보존하고 신발 합계는 기존 owner로 갱신한다. 후속 Health 재전송은 중복 처리하고, 빈 Garmin 요약은 저장된 경로를 지우지 않는다. |
| Garmin 수신 타입·구간 끝 | [GarminWebhook DTO](../src/main/kotlin/com/example/running/domain/garmin/service/dto/GarminWebhook.kt) / [GarminWebhookPayload](../src/main/kotlin/com/example/running/domain/garmin/service/GarminWebhookPayload.kt) / [GarminActivityMapper](../src/main/kotlin/com/example/running/domain/garmin/service/GarminActivityMapper.kt) | 원본 트리는 수신 경계 검증·정규화·event hash에 사용하고 변환기·worker는 요약/상세/샘플/control DTO를 사용한다. provider reader는 문자열→숫자/불리언과 소수→정수 자동 변환을 거부한다. 숫자·문자열 activity ID는 기존대로 허용한다. Mapper는 종료 경계·GPS 변환·측정 구간 생성·경로 배분을 분리하고 IntervalAccumulator가 구간별 거리/활동시간·센서 가중치를 소유한다. 마지막 샘플 이후 남은 활동시간까지 종료 경계를 확보하고, 마지막 항목에 전체 종료 시각과 남은 GPS를 배분해 정지 꼬리도 보존한다. 전체 거리·활동시간과 공통 검증은 유지한다. |
| 업체별 운동 연동 저장 | [ActivityProviderRepository](../src/main/kotlin/com/example/running/domain/activity/repository/ActivityProviderRepository.kt) / [GarminRepository](../src/main/kotlin/com/example/running/domain/garmin/repository/GarminRepository.kt) | 공통 SQL은 provider가 고정된 일반 객체가 소유하고, Spring `@Repository`인 Garmin 저장소가 상속 없이 위임한다. 서비스·워커가 트랜잭션을 소유한다. |
| Garmin 인증 복귀 | [GarminConnectionService](../src/main/kotlin/com/example/running/domain/garmin/service/GarminConnectionService.kt) / [GarminAuthorizationRequest](../src/main/kotlin/com/example/running/domain/garmin/controller/dto/GarminAuthorizationRequest.kt) | appScheme은 app·runtaeho-dev만 허용한다. 스킴과 난수를 결합한 state 전체의 해시를 저장·소비한 뒤 고정된 연동 화면으로 복귀한다. body 없는 기존 요청과 43자 state는 기존 경로를 유지한다. |
| 영속 엔티티 | [BaseDatetime](../src/main/kotlin/com/example/running/domain/common/entity/BaseDatetime.kt) / [CreatedDatetime](../src/main/kotlin/com/example/running/domain/common/entity/CreatedDatetime.kt) / [Flyway migration](../src/main/resources/db/migration) | JPA 공통 필드와 DB 변경 이력 |
| API 로그 | [ApiLoggingInterceptor](../src/main/kotlin/com/example/running/common/interceptor/ApiLoggingInterceptor.kt) | 요청/응답 데이터와 경로별 처리의 실제 구현 |
| 아이템 목록과 도감 | [ItemCatalogRepository](../src/main/kotlin/com/example/running/domain/avatar/repository/ItemCatalogRepository.kt), [ItemSearch](../src/main/kotlin/com/example/running/domain/avatar/controller/dto/ItemSearch.kt) | V1.13.2 기준 인증된 GET /api/v1/items 및 /api/v1/item-catalog/items는 활성 품목을 부위·보유·등급으로 좁힌다. 구버전 itemType보다 itemTypeId가 우선한다. 기본 30개이며 숫자 커서는 마지막 ID에서 현재 정렬값을 다시 읽는다. language 생략 시 사용자 설정을 조회하며 번역이 없으면 내부키를 표시한다. /api/v1/item-catalog/progress는 필터와 무관하게 활성 품목의 전체·부위별 보유 수를 집계한다. 획득 종료와 미출시 구분은 아직 지원하지 않는다. |
| 착장과 염색 저장 | [AvatarController](../src/main/kotlin/com/example/running/domain/avatar/controller/AvatarController.kt) / [AvatarService](../src/main/kotlin/com/example/running/domain/avatar/service/AvatarService.kt) / [UserItemRepository](../src/main/kotlin/com/example/running/domain/avatar/repository/UserItemRepository.kt) | PUT은 전체 교체, POST는 지정 부위만 교체한다. 인증 사용자의 아바타와 활성·미만료 보유품을 검사하고 같은 트랜잭션에서 선택한 염색을 저장한다. 색상 생략 시 기존 값을 유지한다. 대표 아바타 재조회에는 사용자 ID를 사용한다. 응답은 avatarItems, 로그인 정보는 equippedItems를 제공한다. |

## Conventions and Canonical Examples

| 관심사 | 현재 예제/원본 | 확인할 책임 |
| --- | --- | --- |
| 도메인 계층 | [CompletedRunningController](../src/main/kotlin/com/example/running/domain/running/controller/CompletedRunningController.kt) → [CompletedRunningService](../src/main/kotlin/com/example/running/domain/running/service/CompletedRunningService.kt) | controller·서비스·repository 역할과 실제 호출 |
| 검증·트랜잭션 | [RunningAcceptanceService.accept](../src/main/kotlin/com/example/running/domain/running/service/RunningAcceptanceService.kt) | 사용자 소유권·기록 수락·보상·트랜잭션 경계 |
| 입력·오류 변환 | [ControllerAdvice](../src/main/kotlin/com/example/running/exception/ControllerAdvice.kt) | 기존 예외/오류 응답 |
| 설정·의존성 | [build.gradle.kts](../build.gradle.kts) / [config/](../src/main/kotlin/com/example/running/config) | JDK·Kotlin·KSP·Spring 설정 |
| 테스트 예제 | [CompletedRunningServiceTest](../src/test/kotlin/com/example/running/domain/running/service/CompletedRunningServiceTest.kt) | 관측 결과·소유권·중복 보상 경계 |

## Dependency and Ownership

러닝 구간의 MariaDB `DATETIME`은 [배치 저장소](../src/main/kotlin/com/example/running/domain/running/repository/RunningRecordItemRepository.kt)에서 UTC `LocalDateTime`으로 바인딩한다. [실제 DB 회귀](../src/test/kotlin/com/example/running/domain/running/service/RunningAcceptanceDatabaseTest.kt)는 `TZ=Asia/Seoul`과 격리 `GARMIN_TEST_DB_URL`로 실행해 JVM 시간대가 달라도 저장 시각이 UTC인지 확인한다.

기존 controller → service → repository의 실제 호출 관계를 따라 변경한다. 도메인 간 기록·재화·리그 영향은 기존 서비스 경계에서 확인한다. 클라이언트 연동 계약은 [워치 기록 원본](../../runtaeho_app/src/features/watchSync/README.md)과 폰 service의 호출을 연결해 확인한다.

### 사용자 약관

- 인증된 `GET /api/v1/terms`와 `PATCH /api/v1/users/agreement`는 [UserAgreementService](../src/main/kotlin/com/example/running/domain/user/service/UserAgreementService.kt)의 사용자별 활성 배정 약관을 공유한다. 설정의 `GET /api/v1/terms?catalog=true`는 기존 전체 카탈로그를 반환한다.
- 동의 화면은 GET의 `terms`와 함께 받은 `snapshot`을 PATCH의 `requests`와 함께 보낸다. 스냅샷은 사용자와 현재 대상의 ID·유형·버전·링크·필수 여부를 묶는다. 저장 경로는 [배정 행과 약관을 조회하며 잠그고](../src/main/kotlin/com/example/running/domain/user/repository/UserAgreementRepository.kt) 현재 대상과 요청 ID가 일치하며 필수 대상에 동의했는지 확인한 뒤 최초 동의만 기록한다. 잘못된 입력은 400, 대상이나 스냅샷 변경은 409다.
- 동의용 GET의 각 항목은 저장된 `isAgreed`를 반환한다. 저장된 동의에 `false`를 제출하면 철회 없이 409 `TERM_AGREEMENT_STATE_CHANGED`를 반환한다. 앱은 이 코드 또는 문서 변경 코드 `TERM_AGREEMENT_CHANGED`에서 최신 상태를 조회한다. 같은 동의를 재시도하면 기존 동의 시각을 유지한다. 현재 배정으로 동의할 수 없는 경우는 409 `TERM_AGREEMENT_UNAVAILABLE`로 구분한다.
- 기존 요청은 스냅샷 없이 동일 ID 전체를 제출할 수 있다. ID를 유지한 문서 변경은 이 요청으로 감지할 수 없다. 앱은 유형별 한 문서를 표시하므로 중복 유형은 저장을 거절한다. 활성 배정이 없거나 비활성 필수 배정이 미동의인 경우도 거절한다. 신규 배정과 토큰 발급의 필수 동의 확인은 기존 정책을 따른다. 토큰의 동의 판정은 비활성 필수를 포함하며 필수 배정이 비어 있으면 참이다.

### 알림 푸시 배치

- [NotificationMessages](../src/main/kotlin/com/example/running/domain/notification/service/NotificationMessages.kt)는 시스템 알림 생성 시 활성 DB 언어별 제목과 본문을 [메시지 리소스](../src/main/resources/i18n)에서 렌더링해 저장한다. 언어별 파일 이름은 `notifications_<locale>.properties`이며 누락된 키는 한국어 기본 파일을 사용한다. 언어 활성화는 기존 `language` 카탈로그가, 공지 번역은 운영자 입력이 소유한다.
- 현재 리그와 미확인·과거 결과의 순위표는 [findRankingRows](../src/main/kotlin/com/example/running/domain/league/repository/LeagueParticipantRepository.kt)에서 참가자와 현재 대표 아바타 착장을 한 번에 조회한다. [getRankedParticipants](../src/main/kotlin/com/example/running/domain/league/service/LeagueParticipantService.kt)가 참가자별로 묶어 순위를 부여한다. 공통 응답 `participants[].avatar`는 `hairColor`와 `equippedItems`의 `id`, `name`, `itemTypeId`, `unityFilePath`만 제공한다. 봇·탈퇴·비활성 사용자와 대표 아바타가 없는 참가자는 `null`, 착장이 없는 대표 아바타는 빈 아이템 목록을 반환한다.
- [LeagueRankChangeService](../src/main/kotlin/com/example/running/domain/league/service/LeagueRankChangeService.kt)는 시즌 중 승급권 이탈·강등권 진입을 감지한다. 참가·거리·봇 갱신은 `READ COMMITTED`에서 [시즌 행](../src/main/kotlin/com/example/running/domain/league/repository/LeagueRankRepository.kt)을 잠그고 변경 전후 순위를 비교한다. 건강·Garmin 일괄 가져오기는 수락을 마친 뒤 시즌 거리를 한 번 갱신한다. 누적 거리와 달성 시각이 같으면 참가자 ID로 순서를 고정한다.
- [NotificationService](../src/main/kotlin/com/example/running/domain/notification/service/NotificationService.kt)는 시즌 결과·러닝 리마인더·공지의 알림함 항목을 저장하고 등록 이벤트를 발행한다. 공지는 기존 수신자 페이지 단위로 전달한다. [NotificationPushListener](../src/main/kotlin/com/example/running/domain/notification/service/NotificationPushListener.kt)는 이 이벤트와 순위 이탈 이벤트를 커밋 후 기존 스케줄러에서 비동기로 처리한다.
- [NotificationPushRegistrationService](../src/main/kotlin/com/example/running/domain/notification/service/NotificationPushRegistrationService.kt)는 별도 트랜잭션에서 [NotificationPushRepository](../src/main/kotlin/com/example/running/domain/notification/repository/NotificationPushRepository.kt)의 집합 INSERT로 수신 설정과 현재 기기 바인딩을 확인해 등록한다. 순위 이탈은 사용자 행을 잠그고 같은 유형의 `PENDING`, `SENDING`, `RECEIPT_PENDING` 푸시와 같은 이벤트의 재등록을 확인한 뒤 알림함 항목과 큐를 같은 트랜잭션에 저장한다. 큐 등록 실패는 원래 트랜잭션에 영향을 주지 않는다. 프로세스 메모리 이벤트이므로 큐 등록 전에 서버가 종료되면 해당 푸시가 누락될 수 있다.
- [NotificationController](../src/main/kotlin/com/example/running/domain/notification/controller/NotificationController.kt)의 `PATCH /configuration`은 nullable 필드 DTO를 받아 [NotificationRepository.patchConfiguration](../src/main/kotlin/com/example/running/domain/notification/repository/NotificationRepository.kt)의 단일 UPSERT로 지정 항목만 갱신한다. 서비스는 최신 전체 설정을 반환하며 기존 PUT은 출시 앱 호환을 위해 유지한다. PUT·PATCH·timezone 동기화의 세 설정 쓰기는 활성 사용자 id 행을 먼저 잠가 같은 사용자의 동시 UPSERT를 순서화한다. 일반 GET은 비잠금 조회를 유지한다.
- [RunningImportService](../src/main/kotlin/com/example/running/domain/running/service/RunningImportService.kt)는 기존 accepted·통계 포함 활동의 완료 시각이 더 최신으로 교정되면 기존 `NotificationService.recordCompletion`으로 최신 리마인더 기준을 갱신한다. 과거 시각 교정 정책은 별도 결정 사항이다.

- [NotificationScheduler.pushes](../src/main/kotlin/com/example/running/domain/notification/scheduler/NotificationScheduler.kt)는 한 번에 최대 100건을 조회해 [NotificationPushWorker.process](../src/main/kotlin/com/example/running/domain/notification/service/NotificationPushWorker.kt)가 동기로 한 배치를 마칠 때까지 기다린다.
- [NotificationPushRepository](../src/main/kotlin/com/example/running/domain/notification/repository/NotificationPushRepository.kt)는 점유·발송 직전 검사·결과 저장을 각각 집합 UPDATE 한 번으로 처리한다. 서버 간 후보 조회 중복은 허용하고, 배치 토큰으로 점유한 행 및 최종 검사에서 새 토큰으로 갱신된 행만 처리한다. 점유 만료 복구 UPDATE는 별도로 실행한다.
- 최종 검사는 사용자·기기 바인딩·토큰·수신 설정·알림 만료·리마인더 기준·시도 횟수를 재검사한다. 이미 ticket이 있는 행은 발송 시도 횟수를 늘리지 않고 receipt 조회 대상으로만 점유를 갱신한다. 결과 저장과 `DeviceNotRegistered` 기기 비활성화는 같은 소유권·바인딩 조건을 적용한 하나의 UPDATE로 처리한다. HTTP 통신 중 DB 트랜잭션을 유지하지 않는다.
- [NotificationRepository.pushContent](../src/main/kotlin/com/example/running/domain/notification/repository/NotificationRepository.kt)는 알림함과 같은 번역 fallback을 재사용해 내용을 일괄 조회한다. [ExpoPushClient](../src/main/kotlin/com/example/running/domain/notification/service/ExpoPushClient.kt)는 최대 100개 메시지를 한 요청으로 보내고 ticket 배열의 길이와 순서를 확인한다. receipt는 한 요청으로 조회해 ticket ID로 대응시킨다.
- 푸시 payload는 기존 `notificationId`와 수신자 `recipientUserId`를 함께 전달한다. receipt의 발송 제한 오류는 기존 ticket을 원자적으로 제거한 뒤 최대 실제 발송 횟수 안에서 재발송한다. HTTP 429는 별도 `PROVIDER_RATE_LIMITED`로 정규화해 receipt 요청 제한이 재발송을 유발하지 않게 한다.
- [ticket 시각 migration](../src/main/resources/db/migration/V1.11.0__add_notification_ticket_created_datetime.sql)의 nullable `ticket_created_datetime`은 새 ticket 발급 응답을 받은 시각을 저장한다. receipt 추적 기한은 이 시각부터 48시간이다. 기존 NULL ticket은 최초 소유 점유 때 한 번만 유예 시작 시각을 기록하며, 재발송은 ticket과 시각을 함께 제거하고 새 응답 시각을 저장한다.
- [수동 rollback](../deploy/rollback-notification-ticket-time.sql)은 이전 코드 복귀 후 컬럼을 제거한다. 단기 코드 롤백은 컬럼을 유지할 수 있다. 제거했다면 Flyway 성공 이력 때문에 migration이 자동 재실행되지 않으므로, 새 코드 재배포 전에 승인된 동일 ADD COLUMN으로 컬럼을 복구한다. Flyway 이력은 자동 삭제하지 않는다.

Garmin Push URL의 인증 호환과 프록시 로그 경계는 [Nginx 설정](../deploy/nginx/dev-runtaeho.conf.example)이 소유한다.
공유기의 443→443 규칙에 맞춰 Nginx 443과 기존 12643이 같은 loopback 백엔드로 전달한다.
비밀 경로를 기존 receiver의 token query로 내부 변환하며 실제 키는 서버 설정에서만 주입한다.
등록·재전송·복구 절차는 [Garmin 운영 안내](garmin-integration.md)를 따른다.

## Verification Map

작업 폴더: `running/`. JDK 설정과 JUnit 실행은 `build.gradle.kts`, [각 테스트](../src/test/kotlin)의 DB·설정·대역 조건은 해당 테스트가 소유한다.

| 분류 | 프로젝트 폴더에서 사용하는 명령/원본 | 조건·소유 범위 |
| --- | --- | --- |
| 전체 configured tests | `./gradlew test` | JUnit 5·각 테스트의 외부 의존/실행 조건 |
| 알림 SQL·ticket 시각 | `./gradlew test --rerun-tasks --tests "*NotificationDatabaseTest" --tests "*NotificationPushWorkerTest"` | `NOTIFICATION_TEST_DB_URL=jdbc:mariadb://127.0.0.1:<격리 포트>`가 필요하며 3306·3395는 금지한다. 테스트는 임시 `notification_test_*` 스키마 생성·마이그레이션·정리를 수행한다. 선택 비밀번호는 `NOTIFICATION_TEST_DB_PASSWORD`. 환경 변수만 바뀌면 Gradle이 이전 건너뜀 결과를 재사용할 수 있어 `--rerun-tasks`로 실제 실행을 확인한다. |
| 리그 순위표 착장 | `./gradlew test --tests "*LeagueParticipantAvatarTest"` | 여러 착장 행이 한 순위를 이루는지, 현재·결과 응답의 공개 필드와 봇·미보유·빈 착장 표현을 확인한다. 조회 행은 대역이다. |
| 아이템 목록과 도감 | `./gradlew test --rerun-tasks --tests "*ItemCatalogHttpTest" --tests "*ItemCatalogDatabaseTest"` | HTTP는 보안 필터와 서비스 대역을 사용한다. DB 검증은 V1.13.2의 56·68·86종을 읽으며 ITEM_CATALOG_TEST_DB_URL은 jdbc:mariadb://127.0.0.1:3395/running 또는 격리용 13397 포트만 허용한다. 계정은 ITEM_CATALOG_TEST_DB_USERNAME과 ITEM_CATALOG_TEST_DB_PASSWORD로 전달한다. |
| 착장 저장·재조회 | `./gradlew test --tests "*AvatarEquipmentHttpTest" --tests "*AvatarEquipmentDatabaseTest"` | [HTTP](../src/test/kotlin/com/example/running/domain/avatar/controller/AvatarEquipmentHttpTest.kt)는 인증 컨텍스트와 저장소 대역을 사용한다. [DB](../src/test/kotlin/com/example/running/domain/avatar/service/AvatarEquipmentDatabaseTest.kt)는 V1.13.2 도감, 계정·포인트 기준 데이터가 있는 폐기 가능한 격리 복사본에서만 실행한다. AVATAR_EQUIPMENT_TEST_DB_URL=jdbc:mariadb://127.0.0.1:13397/running 및 AVATAR_EQUIPMENT_TEST_DB_USERNAME, AVATAR_EQUIPMENT_TEST_DB_PASSWORD를 설정한다. 테스트 계정과 구매 데이터를 쓰고 정리한다. URL 조건 불일치 시 DB 검사는 생략된다. |
| 리그 구간 이탈 푸시 | `./gradlew test --rerun-tasks --tests '*LeagueRankChangeServiceTest' --tests '*RunningAcceptanceDatabaseTest' --tests '*NotificationDatabaseTest'` | 격리 MariaDB의 `GARMIN_TEST_DB_URL`과 `NOTIFICATION_TEST_DB_URL`을 지정한다. 동시 추월로 컷라인에서 밀린 두 대상, 거리 롤백 후 이벤트 미처리, 큐 오류 격리, 진행 중 중복 차단을 확인한다. |
| 전체 빌드 | `./gradlew build` | 프로젝트 build task와 그 의존 task |
| 로그인 수단 보존 | `./gradlew test --tests "*UserAccountServiceTest" --tests "*UserAccountHttpTest" --tests "*UserAccountDatabaseTest"` | [service 회귀](../src/test/kotlin/com/example/running/domain/user/service/UserAccountServiceTest.kt) / [HTTP 계약](../src/test/kotlin/com/example/running/domain/user/controller/UserAccountHttpTest.kt). [DB 동시성](../src/test/kotlin/com/example/running/domain/user/service/UserAccountDatabaseTest.kt)은 `USER_ACCOUNT_TEST_DB_URL=jdbc:mariadb://127.0.0.1:<격리 포트>/(test_* 또는 *_test)`와 기존 앱 테이블·account_type 데이터가 필요하다. 선택 환경 변수는 `USER_ACCOUNT_TEST_DB_USERNAME`/`USER_ACCOUNT_TEST_DB_PASSWORD`; schema 생성 없이 DML fixture/cleanup만 실행하며 URL 미설정 시 건너뛴다. |
| 사용자별 약관 동의 | `./gradlew test --tests "*TermAgreementHttpTest"` | [HTTP 계약](../src/test/kotlin/com/example/running/domain/term/controller/TermAgreementHttpTest.kt)은 인증 사용자별 GET·카탈로그, 오래된 스냅샷과 잘못된 대상 거절, 기존 PATCH·재시도 호환을 검증한다. 저장소와 HTTP 요청의 인증 사용자 컨텍스트는 테스트에서 제공한다. |
| 기록 수락·검증 | `./gradlew test --tests "*CompletedRunningServiceTest" --tests "*RunningValidationServiceTest"` | 해당 단위 테스트 |
| 구간 센서 저장·HTTP | `./gradlew test --tests "*CompletedRunningServiceTest" --tests "*CompletedRunningHttpTest" --tests "*RunningImportServiceGpsTest" --tests "*GarminActivityMapperTest"` | 서로 다른 구간 값의 저장·전체 합계 보존, 기존 JSON/optional items 바인딩·잘못된 합계 거부·원본 GPS 보존. 저장소 대역 사용 여부는 각 테스트를 따른다. |
| 연동 로그 예제 | `./gradlew test --tests "*GarminLoggingTest"` | Garmin 로깅 테스트의 대상 범위 |
| Garmin 원본 교정 | `./gradlew test --tests "*GarminRunningImportTest"` | metadata·레거시 출처별 교정, 원본 시간·단일 후보 경계, 거리·GPS·신발 합계, 후속 요약/Health 재전송 및 포인트·리그 스냅샷 보존을 검증한다. 저장소는 대역이며 실제 DB·Garmin 전송을 증명하지 않는다. |
| 연동 저장·프록시 경계 | `./gradlew test --tests "*GarminDatabaseTest"` | [GarminDatabaseTest](../src/test/kotlin/com/example/running/domain/garmin/service/GarminDatabaseTest.kt)의 격리 MariaDB 조건. Spring 예외 변환 프록시를 거친 저장소의 미연결 조회·연결·state·inbox·provider 격리 시나리오. 실행 여부와 결과는 작업 계획에서 구분한다. |
| 집계·재화 예제 | `./gradlew test --tests "*RunningStatisticsTest" --tests "*UserPointHistoryServicePaginationTest"` | 각 클래스의 조건 |
| DB·HTTP 경계 | [DB 테스트 구성](../src/test/kotlin/com/example/running/domain/running/service/RunningAcceptanceDatabaseTest.kt) / [HTTP 테스트 구성](../src/test/kotlin/com/example/running/domain/running/controller/CompletedRunningHttpTest.kt) | 접속·설정·소유 데이터 조건을 해당 테스트에서 확인 |
| 컴파일·패키징 | `./gradlew compileKotlin compileTestKotlin`; `./gradlew bootJar` | Gradle/KSP·JDK 설정; compileTestKotlin은 테스트 소스 컴파일이며 테스트를 실행하지 않음 |
| 배포 | [GitHub 수동 배포](../deploy/README.md) · [서버 스크립트 참고본](../deploy/blue-green-deploy.sh) | 서버·컨테이너·Nginx 실행 범위 |

Nginx 인증 전달·대용량 body·비밀 로그 회귀는 설치된 Nginx가 있는 환경에서
`NGINX_BIN=/usr/sbin/nginx python3 deploy/nginx/test_garmin_webhook_proxy.py`로 실행한다.
localhost의 격리 프록시와 가상 upstream을 사용하며 운영 설정·DB·Garmin 데이터는 변경하지 않는다.

## 생성물과 환경 경로

`build/`, `bin/`, `.gradle/`, `.kotlin/`은 빌드·도구 산출물이다. DB 변경의 소유 원본은 `src/main/resources/db/migration/`이다. 자격증명과 환경 파일의 경로 관계는 [.gitignore](../.gitignore) 및 실행 구성을 따른다.
- [V1.12.0](../src/main/resources/db/migration/V1.12.0__remove_new_cloth_04.sql)은 상의 New_Cloth_04(이전 키 New_Cloth_4)를 삭제한다. 개발 DB에서 Flyway를 실행하기 전에 대상 행의 유일성, 보유·착용·포인트 참조와 원본 백업을 확인한다. 로컬 ID는 다른 환경의 식별자로 사용하지 않는다.
- [V1.13.0](../src/main/resources/db/migration/V1.13.0__add_item_catalog.sql)부터 부위 코드·마지막 발급 번호는 item_type, 순번·무료 여부·등급은 item, 언어별 표시 이름은 item_translation과 language가 소유한다. item.name은 기존 리소스 키다.
- [V1.13.1](../src/main/resources/db/migration/V1.13.1__backfill_item_catalog.sql)은 로컬 56개 키와 HR 32·CL 13·PT 12 발급값을 명시한다. 개발에서는 자동 실행 전에 백업하고 대상 목록, 과거 발급값, 무료 지정, ko·ja를 대조한다. 다른 환경의 추가 품목이나 이미 발급한 번호를 자동 처리하지 않는다. V1.13.1에서 멈춰 이관 결과를 확인한 뒤 [V1.13.2](../src/main/resources/db/migration/V1.13.2__enforce_item_catalog.sql)의 필수값·등급 제약을 적용한다. 신규 등록 시 catalog_no와 is_free가 필요하며 번호 발급은 부위 행 잠금과 같은 트랜잭션에서 처리해야 한다.
- [4부위 등록](../docker/register-sprout-shoes.sql)은 MariaDB CLI용 수동 DML이다. 기존 56종 또는 68종에서 헤어 37·상의 17·하의 16·신발 16종과 한일 번역 172행으로 전환한다. SHOE는 타입 4, SH1~16이다. 기존 18종과 New_Shoe_02는 무료다. 유료 상품은 일반·희귀·영웅·전설 순으로 1,000·2,000·4,000·8,000P이고 신발은 각각 절반이다. 구매 시 서버 item.point를 적용한다. 사전 백업 후 기존 키·가격·등급과 발급값을 대조한다. 일치하는 86종 재실행은 값이 바뀌지 않는다.
- [기본 신발 지급](../docker/grant-default-sprout-shoes.sql)은 등록 후 신발 선택을 열기 전 점검 시간에만 실행한다. 활성 계정의 새싹 러너 보유권과 아바타의 빈 신발 슬롯을 채운다. 백업과 함께 RETURNING 결과의 보유 ID 및 착장 복합키를 보관한다. 사용자 포인트와 기존 하의는 변경하지 않는다. 신규 가입은 UserItemService.createDefault를 사용한다.
- 아래 12종과 표시명 SQL은 과거 68종 재현용이다. 86종 전환에는 위 두 스크립트만 사용한다.
- [새싹 12종 등록](../docker/register-sprout-items.sql)은 로컬 MariaDB V1.13.2의 56종에만 적용하는 수동 SQL이다. 원격 배포나 Flyway 자동 실행에 포함하지 않는다. 앱이 새싹 전용 키를 지원하는지 확인한 뒤 로컬 도감 원본을 백업하고 mariadb CLI 새 세션에서 실행한다. HR33~36, CL14~17, PT13~16을 각 1,000P로 등록하고 ko·ja 이름을 추가한다. 기본 지급은 유지한다. 재실행이나 충돌 시 등록을 중단한다. 등록 후 활성 68종과 번역 136행, 기본 정렬 30·30·8건, 격리 복사본에서 부위별 구매와 착장 저장을 검사한다.
- [로컬 표시명 정정](../docker/rename-sprout-items.sql)은 item_translation 백업 후 로컬 mariadb CLI에서 별도로 실행한다. HR28·CL10·PT2·PT6의 한·일 이름 8행만 바꾸며 기존 값 불일치나 재실행 시 전체를 롤백한다. 서버 자동 배포에는 포함하지 않는다.
- [앱 에셋 호환](../src/main/kotlin/com/example/running/domain/avatar/AvatarAssets.kt)은 HTTP 요청의 X-Avatar-Assets 값 sprout-11-shoes는 86종, sprout-11은 68종, 그 외는 56종을 지원한다. 신발 등록 후 구버전의 유료 하의 구매는 차감 전 409로 거절한다. 미지정·미지원 앱에는 목록·도감·진척도·내 정보·아바타·리그에서 신규 키를 제외한다. 구버전의 전체 저장과 해제는 숨긴 부위를 유지하고 그 부위를 교체하려 하면 409로 되돌린다. 헤더와 별도로 보유·계정 검사를 수행한다.
- 구매 시 같은 트랜잭션 안에서 먼저 구매자 행을 잠그고 보유 상태, 활성 상품 및 가격, 잔액을 확인한다. 중복 보유나 잔액 부족은 409, 비어 있거나 잘못된 상품 목록은 400이다. 동시 구매·구버전 저장·신발 교체 검사는 86종이 등록된 격리 복사본에서 실행한다.


## Linked Sources

| Source | 소유 주제 | 적용 범위 | 근거 |
| --- | --- | --- | --- |
| [Dockerfile](../Dockerfile) | 컨테이너 실행 설정 | 백엔드 | JAR·profile |
