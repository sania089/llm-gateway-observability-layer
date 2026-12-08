package com.gateway.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.HandlerExceptionResolver;

class ApiKeyAuthFilterTest {

    @Test
    void failsClosedThroughTheErrorHandlerWhenTheDatabaseIsDown() throws Exception {
        var service = mock(ApiKeyService.class);
        var resolver = mock(HandlerExceptionResolver.class);
        var failure = new DataAccessResourceFailureException("connection refused");
        when(service.authenticate("gw-key")).thenThrow(failure);
        var request = new MockHttpServletRequest("POST", "/v1/chat/completions");
        request.addHeader("Authorization", "Bearer gw-key");
        var response = new MockHttpServletResponse();
        var chain = new MockFilterChain();

        new ApiKeyAuthFilter(service, resolver).doFilter(request, response, chain);

        verify(resolver).resolveException(request, response, null, failure);
        assertThat(chain.getRequest()).isNull();
    }
}
