package com.gateway.prompt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.gateway.common.error.GatewayException;
import com.gateway.provider.ChatMessage;
import com.gateway.provider.ChatRequest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.jdbc.JdbcTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** The registry against real Postgres; skipped automatically when Docker is unavailable. */
@JdbcTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Testcontainers(disabledWithoutDocker = true)
@ImportAutoConfiguration(JacksonAutoConfiguration.class)
@Import({PromptRepository.class, PromptService.class})
class PromptServiceTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final List<ChatMessage> FIRST = List.of(new ChatMessage("system", "Help with {{product}}."));
    private static final List<ChatMessage> SECOND = List.of(new ChatMessage("system", "Be brief."));

    @Autowired
    private PromptService prompts;

    private static ChatRequest request(String prompt, Map<String, String> variables, ChatMessage... messages) {
        return new ChatRequest("m", List.of(messages), null, null, null, null, null, prompt, variables);
    }

    private PromptResolution resolve(String reference) {
        return prompts.resolve(request(reference, Map.of("product", "billing")), 10_000);
    }

    private void createTwoVersions() {
        prompts.create("support-bot", FIRST, "sam");
        prompts.addVersion("support-bot", SECOND, "alex");
    }

    private static void assertFails(Runnable action, String code) {
        assertThatThrownBy(action::run)
                .isInstanceOfSatisfying(GatewayException.class, ex -> assertThat(ex.code()).isEqualTo(code));
    }

    @Test
    void numbersVersionsAndStoresTheirVariables() {
        createTwoVersions();

        assertThat(prompts.get("support-bot").latestVersion()).isEqualTo(2);
        assertThat(prompts.versions("support-bot", 10, 0)).extracting(PromptVersion::version).containsExactly(2, 1);
        var first = prompts.version("support-bot", 1);
        assertThat(first.messages()).isEqualTo(FIRST);
        assertThat(first.variables()).containsExactly("product");
        assertThat(first.createdBy()).isEqualTo("sam");
        assertThat(prompts.list(10, 0)).extracting(PromptSummary::name).containsExactly("support-bot");
    }

    @Test
    void placesTheRenderedPromptBeforeTheRequestsOwnMessages() {
        createTwoVersions();
        var question = new ChatMessage("user", "Why was I charged?");

        var resolution = prompts.resolve(
                request("support-bot@1", Map.of("product", "billing"), question), 10_000);

        assertThat(resolution.request().messages())
                .containsExactly(new ChatMessage("system", "Help with billing."), question);
        assertThat(resolution.request().prompt()).isNull();
        assertThat(resolution.request().variables()).isNull();
        assertThat(resolution.prompt()).contains(new PromptRef("support-bot", 1));
    }

    @Test
    void leavesARequestWithoutAPromptAlone() {
        var plain = request(null, null, new ChatMessage("user", "Hi"));

        assertThat(prompts.resolve(plain, 10_000).request()).isSameAs(plain);
    }

    @Test
    void followsAnAliasThroughPromotionAndRollback() {
        createTwoVersions();
        prompts.promote("support-bot", "prod", 1);
        assertThat(resolve("support-bot@prod").prompt()).contains(new PromptRef("support-bot", 1));

        assertThat(prompts.promote("support-bot", "prod", 2).previousVersion()).isEqualTo(1);
        assertThat(resolve("support-bot@prod").prompt()).contains(new PromptRef("support-bot", 2));

        assertThat(prompts.rollBack("support-bot", "prod").version()).isEqualTo(1);
        assertThat(resolve("support-bot@prod").prompt()).contains(new PromptRef("support-bot", 1));
        // A second rollback must not flip back to the version that was just rolled away from.
        assertFails(() -> prompts.rollBack("support-bot", "prod"), "nothing_to_roll_back");
    }

    @Test
    void keepsTheRollbackTargetWhenAnAliasIsPromotedToTheVersionItHas() {
        createTwoVersions();
        prompts.promote("support-bot", "prod", 1);
        prompts.promote("support-bot", "prod", 2);

        assertThat(prompts.promote("support-bot", "prod", 2).previousVersion()).isEqualTo(1);
    }

    @Test
    void reportsWhatCannotBeFound() {
        createTwoVersions();

        assertFails(() -> resolve("support-bot@prod"), "prompt_not_found");
        assertFails(() -> resolve("support-bot@9"), "prompt_not_found");
        assertFails(() -> resolve("other@1"), "prompt_not_found");
        assertFails(() -> resolve("support-bot"), "invalid_prompt_reference");
        assertFails(() -> prompts.promote("support-bot", "prod", 9), "prompt_not_found");
        assertFails(() -> prompts.rollBack("support-bot", "prod"), "prompt_not_found");
        assertFails(() -> prompts.addVersion("other", FIRST, "sam"), "prompt_not_found");
        assertFails(() -> prompts.versions("other", 10, 0), "prompt_not_found");
    }

    @Test
    void refusesATakenName() {
        createTwoVersions();

        assertFails(() -> prompts.create("support-bot", SECOND, "sam"), "prompt_exists");
        assertThat(prompts.get("support-bot").latestVersion()).isEqualTo(2);
    }
}
