package com.eventticketing.common.exception;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;

class ApiErrorContractTest {
    @Test
    void clientsCanRecognizeTablePromptsWithoutParsingHumanText() {
        var handler = new GlobalExceptionHandler();
        var request = new MockHttpServletRequest("POST", "/layout");
        var code = "TABLE_CHANGE_CONFIRMATION_REQUIRED";
        var answer = handler.handleApiException(new BusinessRuleException(code, "تأكيد التعديل"), request);
        assertThat(answer.getStatusCode().value()).isEqualTo(422);
        assertThat(answer.getBody().code()).isEqualTo(code);
        assertThat(handler.handleApiException(new BusinessRuleException("Confirm table changes:"), request)
                .getBody().code()).isNull();
    }
}
