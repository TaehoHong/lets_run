package com.example.running.exception

import org.springframework.http.HttpStatus

enum class ApiError(val status: HttpStatus, val message: String, val code: String? = null) {


    //Auth
    NOT_AUTHORIZED(HttpStatus.FORBIDDEN, "Not authorized"),
    INVALID_TEST_LOGIN(HttpStatus.UNAUTHORIZED, "이메일 또는 비밀번호를 확인해주세요.", "INVALID_TEST_LOGIN"),

    BAD_REQUEST_FIELD_VALID_ERROR(HttpStatus.BAD_REQUEST, "입력값을 확인해주세요."),
    NOT_FOUND_USER_ACCOUNT(HttpStatus.NOT_FOUND, "유저 계정이 존재하지 않습니다."),

    // User
    NOT_FOUND_USER(HttpStatus.NOT_FOUND, "Not Found User"),
    ACCOUNT_ALREADY_IN_USE(HttpStatus.CONFLICT, "이미 존재하는 이메일입니다.", "ACCOUNT_ALREADY_IN_USE"),
    APPLE_TOKEN_REVOCATION_FAILED(HttpStatus.SERVICE_UNAVAILABLE, "Apple 연결 해제에 실패했습니다. 잠시 후 다시 시도해주세요.", "APPLE_TOKEN_REVOCATION_FAILED"),
    LAST_ACCOUNT_CANNOT_DISCONNECT(HttpStatus.BAD_REQUEST, "마지막 계정은 해제할 수 없습니다.", "LAST_ACCOUNT_CANNOT_DISCONNECT"),
    INVALID_TERM_AGREEMENT(HttpStatus.BAD_REQUEST, "약관 동의 항목을 확인해주세요.", "INVALID_TERM_AGREEMENT"),
    TERM_AGREEMENT_CHANGED(HttpStatus.CONFLICT, "약관이 변경되었습니다. 새 약관을 확인해주세요.", "TERM_AGREEMENT_CHANGED"),
    TERM_AGREEMENT_STATE_CHANGED(HttpStatus.CONFLICT, "저장된 약관 동의 상태를 다시 확인해주세요.", "TERM_AGREEMENT_STATE_CHANGED"),
    TERM_AGREEMENT_UNAVAILABLE(HttpStatus.CONFLICT, "현재 약관에 동의할 수 없습니다.", "TERM_AGREEMENT_UNAVAILABLE"),


    // Follow
    INVALID_FRIEND_REQUEST(HttpStatus.BAD_REQUEST, "Invalid friend request", "INVALID_FRIEND_REQUEST"),
    INVALID_FRIEND_CODE(HttpStatus.BAD_REQUEST, "Invalid friend code", "INVALID_FRIEND_CODE"),
    FRIEND_CODE_NOT_FOUND(HttpStatus.NOT_FOUND, "Friend code not found", "FRIEND_CODE_NOT_FOUND"),
    INVITATION_UNAVAILABLE(HttpStatus.NOT_FOUND, "Invitation unavailable", "INVITATION_UNAVAILABLE"),
    CANNOT_FOLLOW_SELF(HttpStatus.BAD_REQUEST, "Cannot follow yourself", "CANNOT_FOLLOW_SELF"),

    // Achievement
    TITLE_NOT_OWNED(HttpStatus.BAD_REQUEST, "Title not owned", "TITLE_NOT_OWNED"),

    // Shoe
    NOT_FOUND_SHOE(HttpStatus.NOT_FOUND, "Not Found Shoe"),



    // Account
    INVALID_REQUEST_ACCOUNT_TYPE(HttpStatus.BAD_REQUEST, "Bad Request AccountType"),
}
