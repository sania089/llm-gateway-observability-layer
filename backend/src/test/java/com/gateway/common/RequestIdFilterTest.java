package com.gateway.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class RequestIdFilterTest {

    private final RequestIdFilter filter = new RequestIdFilter();
    private final AtomicReference<String> logged = new AtomicReference<>();

    private String filtered(String supplied) throws Exception {
        var request = new MockHttpServletRequest("POST", "/v1/chat/completions");
        if (supplied != null) {
            request.addHeader(RequestIdFilter.HEADER, supplied);
        }
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, (req, res) -> logged.set(MDC.get(RequestIdFilter.MDC_KEY)));
        return response.getHeader(RequestIdFilter.HEADER);
    }

    @Test
    void keepsTheClientsIdAndLogsUnderItOnlyForTheRequest() throws Exception {
        assertThat(filtered("trace-42")).isEqualTo("trace-42");
        assertThat(logged).hasValue("trace-42");
        assertThat(MDC.get(RequestIdFilter.MDC_KEY)).isNull();
    }

    @Test
    void createsAnIdWhenNoneIsSent() throws Exception {
        String id = filtered(null);

        assertThat(UUID.fromString(id)).isNotNull();
        assertThat(logged).hasValue(id);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "has space", "quote\"d", "line\nbreak",
            "0123456789012345678901234567890123456789012345678901234567890123x"})
    void replacesAnIdThatIsUnsafeToLog(String unsafe) throws Exception {
        assertThat(filtered(unsafe)).isNotEqualTo(unsafe);
    }
}
