package com.gateway.prompt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.gateway.common.error.GatewayException;
import com.gateway.provider.ChatMessage;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PromptTemplateTest {

    private static PromptVersion template(ChatMessage... messages) {
        var list = List.of(messages);
        return new PromptVersion(1, list, PromptTemplate.variables(list), "tester", Instant.EPOCH);
    }

    private static ChatMessage system(String content) {
        return new ChatMessage("system", content);
    }

    @Test
    void listsEachVariableOnceInOrderOfFirstUse() {
        var messages = List.of(system("{{product}} help for {{ name }}"), new ChatMessage("user", "{{product}}?"));

        assertThat(PromptTemplate.variables(messages)).containsExactly("product", "name");
    }

    @Test
    void treatsSingleBracesAsText() {
        assertThat(PromptTemplate.variables(List.of(system("Reply as {\"a\": {\"b\": 1}}")))).isEmpty();
    }

    @Test
    void rejectsAMalformedPlaceholder() {
        assertThatThrownBy(() -> PromptTemplate.variables(List.of(system("Hi {{user-name}}"))))
                .isInstanceOfSatisfying(GatewayException.class,
                        ex -> assertThat(ex.code()).isEqualTo("invalid_template"));
    }

    @Test
    void fillsEveryPlaceholderAndKeepsRoles() {
        var template = template(system("You help {{name}} with {{product}}."), new ChatMessage("user", "{{name}}"));

        assertThat(PromptTemplate.render(template, Map.of("name", "Sam", "product", "billing"), 1_000))
                .containsExactly(system("You help Sam with billing."), new ChatMessage("user", "Sam"));
    }

    @Test
    void insertsValuesLiterally() {
        var template = template(system("Say {{a}} then {{b}}"));

        assertThat(PromptTemplate.render(template, Map.of("a", "{{b}} $1 \\n", "b", "done"), 1_000))
                .containsExactly(system("Say {{b}} $1 \\n then done"));
    }

    @Test
    void namesEveryMissingVariable() {
        var template = template(system("{{a}} {{b}} {{c}}"));

        assertThatThrownBy(() -> PromptTemplate.render(template, Map.of("b", "x"), 1_000))
                .isInstanceOfSatisfying(GatewayException.class,
                        ex -> assertThat(ex.code()).isEqualTo("missing_prompt_variables"))
                .hasMessage("Missing prompt variables: a, c");
    }

    @Test
    void ignoresVariablesTheVersionDoesNotUse() {
        assertThat(PromptTemplate.render(template(system("Hi")), Map.of("unused", "x"), 1_000))
                .containsExactly(system("Hi"));
    }

    @Test
    void stopsRenderingBeyondTheSizeLimitAcrossMessages() {
        var template = template(system("{{a}}"), new ChatMessage("user", "{{a}}"));

        assertThatThrownBy(() -> PromptTemplate.render(template, Map.of("a", "123456"), 10))
                .isInstanceOfSatisfying(GatewayException.class,
                        ex -> assertThat(ex.code()).isEqualTo("request_too_large"));
    }
}
