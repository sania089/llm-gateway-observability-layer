package com.gateway.proxy;

import com.gateway.auth.ApiKeyPrincipal;
import com.gateway.cache.CacheDirectives;
import com.gateway.provider.ChatRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ChatController {

    static final String CACHE_HEADER = "x-gateway-cache";

    private final ProxyService proxyService;
    private final ChatStreamer chatStreamer;

    public ChatController(ProxyService proxyService, ChatStreamer chatStreamer) {
        this.proxyService = proxyService;
        this.chatStreamer = chatStreamer;
    }

    /** Returns a ChatResponse, or an SseEmitter when {@code stream: true}; hence the Object type. */
    @PostMapping("/v1/chat/completions")
    public Object createChatCompletion(
            @Valid @RequestBody ChatRequest request,
            @RequestAttribute(ApiKeyPrincipal.REQUEST_ATTRIBUTE) ApiKeyPrincipal caller,
            @RequestHeader(value = HttpHeaders.CACHE_CONTROL, required = false) String cacheControl,
            HttpServletResponse servletResponse) {
        var exchange = proxyService.prepare(
                request, caller, CacheDirectives.parse(cacheControl), servletResponse::setHeader);
        servletResponse.setHeader(CACHE_HEADER, exchange.cacheStatus().name());
        return request.isStreaming() ? chatStreamer.open(exchange) : proxyService.chat(exchange);
    }
}
