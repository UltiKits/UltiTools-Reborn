package com.ultikits.ultitools.utils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.intThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.contract.ContractFixtures;
import com.ultikits.ultitools.stub.StubCatalogue;
import com.ultikits.ultitools.utils.ModuleListings.Problem;
import com.ultikits.ultitools.utils.ModuleListings.Sort;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;

/** The searches and module cards behind the administration pages, over real loopback HTTP. */
@Timeout(60)
class ModuleListingsTest {
    private static final String MODULES = "/v1/catalogue/modules";
    private static final String DEMO = MODULES + "/" + StubCatalogue.MODULE;
    private static final String LIST = ContractFixtures.CATALOGUE_ROOT + "/fixtures/modulesList/response/valid/";

    private StubCatalogue stub;
    private MockedStatic<UltiTools> ultiTools;

    @BeforeEach
    void start() throws IOException {
        ultiTools = mockStatic(UltiTools.class);
        ultiTools.when(UltiTools::getPluginVersion).thenReturn(718);
        stub = StubCatalogue.start();
        PluginInstallUtils.setBaseUrlForTesting(stub.baseUrl());
    }

    @AfterEach
    void stop() {
        PluginInstallUtils.resetBaseUrl();
        stub.close();
        ultiTools.close();
    }

    private ModuleListings.Answer<ModuleListings.Page> first() {
        return ModuleListings.search("", Sort.POPULAR, 1, 5);
    }

    @Test
    void readsWhatTheCatalogueListsAboutEachModule() throws IOException {
        stub.serveVendored(MODULES, 200, ContractFixtures.resource(LIST + "page.json"));

        var page = first().value();

        assertThat(page.total()).isEqualTo(2);
        assertThat(page.modules()).containsExactly(
                new ModuleListings.Module("ultikits.kits", "UltiKits", "Starter kits with cooldowns and permissions.",
                        "1.2.0", 1520, 3),
                new ModuleListings.Module("ultikits.chat", "UltiChat", "Chat formatting and channels.", null, 0, 0));
    }

    @Test
    void anEmptyPageIsAnAnswerAndNotAProblem() throws IOException {
        stub.serveVendored(MODULES, 200, ContractFixtures.resource(LIST + "empty-page.json"));

        assertThat(first().problem()).isNull();
        assertThat(first().value().modules()).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '"', value = {
        "chat|chat",
        "\"  two words \"|two%20words",
        "a&sort=name|a%26sort%3Dname",
        "50%+#?/|50%25%2B%23%3F%2F",
        "聊天|%E8%81%8A%E5%A4%A9"})
    void theSearchTextStaysOneEncodedParameter(String text, String encoded) {
        ModuleListings.search(text, Sort.NAME, 2, 5);

        assertThat(stub.requests().getLast().query()).isEqualTo("page=2&pageSize=5&sort=name&q=" + encoded);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    void blankTextIsNotSent(String text) {
        ModuleListings.search(text, Sort.POPULAR, 1, 5);

        assertThat(stub.requests().getLast().query()).isEqualTo("page=1&pageSize=5&sort=popular");
    }

    @ParameterizedTest
    @CsvSource({"422, REFUSED, 422", "500, REFUSED, 500", "404, MISSING, 0"})
    void aRefusalKeepsItsStatus(int status, Problem problem, int reported) {
        String code = status == 404 ? "not_found" : "refused";
        stub.serveVendored(MODULES, status, "{\"error\":{\"code\":\"" + code + "\",\"message\":\"no\"}}");

        var answer = first();

        assertThat(answer.value()).isNull();
        assertThat(answer.problem()).isEqualTo(problem);
        assertThat(answer.status()).isEqualTo(reported);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{\"data\":{\"items\":[]}}",
        "{\"data\":{\"items\":[],\"total\":-1}}",
        "{\"data\":{\"total\":1}}",
        "{\"data\":{\"items\":[7],\"total\":1}}",
        "{\"data\":{\"items\":[{\"name\":\"NoIdentifier\"}],\"total\":1}}"})
    void anAnswerWithoutTheRequiredFieldsIsUnreadable(String body) {
        stub.serveVendored(MODULES, 200, body);

        assertThat(first().problem()).isEqualTo(Problem.UNREADABLE);
    }

    @Test
    void aCatalogueThatDoesNotAnswerIsUnreachable() {
        stub.close();

        assertThat(first().problem()).isEqualTo(Problem.UNREACHABLE);
        assertThat(ModuleListings.details(StubCatalogue.MODULE).problem()).isEqualTo(Problem.UNREACHABLE);
    }

    @Test
    void aCatalogueThatTimesOutIsUnreachable() throws IOException {
        var connection = mock(HttpURLConnection.class);
        when(connection.getResponseCode()).thenThrow(new SocketTimeoutException("Read timed out"));
        when(connection.getInputStream()).thenThrow(new SocketTimeoutException("Read timed out"));
        try (var tls = mockStatic(FrameworkTls.class)) {
            tls.when(() -> FrameworkTls.open(any(URL.class))).thenReturn(connection);

            assertThat(first().problem()).isEqualTo(Problem.UNREACHABLE);
        }
        verify(connection).setReadTimeout(intThat(limit -> limit > 0));
        verify(connection).getResponseCode();
    }

    @Test
    void detailsHoldTheDescriptionAndTheInstallableVersions() {
        var details = ModuleListings.details(StubCatalogue.MODULE).value();

        assertThat(details.module().identifier()).isEqualTo(StubCatalogue.MODULE);
        assertThat(details.description()).isNotBlank();
        assertThat(details.versions()).contains(StubCatalogue.VERSION).doesNotContain(StubCatalogue.LICENSED_VERSION);
    }

    @Test
    void aModuleWithoutInstallableVersionsStillHasDetails() {
        stub.mode(StubCatalogue.Mode.NO_COMPATIBLE_VERSION);

        var answer = ModuleListings.details(StubCatalogue.MODULE);

        assertThat(answer.problem()).isNull();
        assertThat(answer.value().versions()).isEmpty();
    }

    @Test
    void aVersionListThatFailsIsAProblemAndNotAnEmptyList() {
        stub.serveVendored(DEMO + "/versions", 500, "{}");

        assertThat(ModuleListings.details(StubCatalogue.MODULE).problem()).isEqualTo(Problem.UNREACHABLE);
    }

    @Test
    void anUnknownModuleIsMissing() {
        assertThat(ModuleListings.details("nobody.nothing").problem()).isEqualTo(Problem.MISSING);
        assertThat(List.of(stub.paths().getLast())).containsExactly(MODULES + "/nobody.nothing");
    }
}
