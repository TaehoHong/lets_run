package com.example.running.domain.payment.exception

class InvalidPurchaseException : RuntimeException("구매 정보를 확인할 수 없습니다.")
class StoreUnavailableException : RuntimeException("결제 확인을 잠시 후 다시 시도해 주세요.")
