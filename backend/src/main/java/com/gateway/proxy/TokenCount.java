package com.gateway.proxy;

import com.gateway.cost.TokenEstimator;
import com.gateway.provider.ChatRequest;
import com.gateway.provider.ChatResponse;

/** The tokens one call consumed, either as reported by the provider or estimated from text length. */
record TokenCount(int prompt, int completion, int total, boolean estimated) {

    static TokenCount reported(ChatResponse.Usage usage) {
        return new TokenCount(usage.promptTokens(), usage.completionTokens(), usage.totalTokens(), false);
    }

    ChatResponse.Usage toUsage() {
        return new ChatResponse.Usage(prompt, completion, total);
    }

    static TokenCount estimate(ChatRequest request, long completionCharacters) {
        int prompt = TokenEstimator.estimate(request.inputCharacters());
        int completion = TokenEstimator.estimate(completionCharacters);
        return new TokenCount(prompt, completion, prompt + completion, true);
    }
}
