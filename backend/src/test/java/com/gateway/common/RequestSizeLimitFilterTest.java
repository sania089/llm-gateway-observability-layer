package com.gateway.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.gateway.common.error.GatewayException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.util.unit.DataSize;
import org.springframework.web.servlet.HandlerExceptionResolver;

class RequestSizeLimitFilterTest {

    private final HandlerExceptionResolver resolver = mock(HandlerExceptionResolver.class);
    private final RequestSizeLimitFilter filter = new RequestSizeLimitFilter(DataSize.ofBytes(10), resolver);
    private final MockHttpServletResponse response = new MockHttpServletResponse();
    private final MockFilterChain chain = new MockFilterChain();

    @Test
    void passesABodyWithinTheLimit() throws Exception {
        var request = request("0123456789");

        filter.doFilter(request, response, chain);

        assertThat(chain.getRequest()).isSameAs(request);
        verify(resolver, never()).resolveException(any(), any(), any(), any());
    }

    @Test
    void rejectsADeclaredLengthOverTheLimit() throws Exception {
        filter.doFilter(request("0123456789x"), response, chain);

        assertRejected();
    }

    @Test
    void rejectsAChunkedBodyOverTheLimit() throws Exception {
        filter.doFilter(chunked("0123456789x"), response, chain);

        assertRejected();
    }

    @Test
    void replaysAChunkedBodyWithinTheLimit() throws Exception {
        filter.doFilter(chunked("hello"), response, chain);

        assertThat(chain.getRequest().getInputStream().readAllBytes()).asString().isEqualTo("hello");
    }

    private void assertRejected() {
        var error = ArgumentCaptor.forClass(Exception.class);
        verify(resolver).resolveException(any(), any(), isNull(), error.capture());
        assertThat(((GatewayException) error.getValue()).status()).isEqualTo(HttpStatus.PAYLOAD_TOO_LARGE);
        assertThat(chain.getRequest()).isNull();
    }

    private static MockHttpServletRequest request(String body) {
        var request = new MockHttpServletRequest("POST", "/v1/chat/completions");
        request.setContent(body.getBytes());
        return request;
    }

    private static MockHttpServletRequest chunked(String body) {
        var request = new MockHttpServletRequest("POST", "/v1/chat/completions") {
            @Override
            public long getContentLengthLong() {
                return -1;
            }
        };
        request.setContent(body.getBytes());
        request.addHeader("Transfer-Encoding", "chunked");
        return request;
    }
}
