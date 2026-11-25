package com.wowcompanion;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.wowcompanion.security.SecurityProperties;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.slf4j.LoggerFactory;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Testcontainers
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@Import({DatabaseIntegrationTest.ErrorRoutes.class, DatabaseIntegrationTest.SecurityRoutes.class})
@Sql(scripts = "/fixtures/cleanup-synthetic-data.sql",
        executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spring.datasource.password=unused-test-placeholder",
                "management.server.port=0"
        })
class DatabaseIntegrationTest {
    private final HttpClient httpClient = HttpClient.newHttpClient();

    @Container
    @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18.7");

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private SecurityProperties securityProperties;

    @Autowired
    private Environment environment;

    @Autowired
    private ApplicationContext applicationContext;

    @LocalServerPort
    private int serverPort;

    @LocalManagementPort
    private int managementPort;

    @Test
    @Order(1)
    void connectsToPostgres() {
        assertEquals(1, jdbcTemplate.queryForObject("SELECT 1", Integer.class));
        assertEquals("PostgreSQL", jdbcTemplate.execute(
                (org.springframework.jdbc.core.ConnectionCallback<String>) connection ->
                        connection.getMetaData().getDatabaseProductName()));
    }

    @Test
    @Order(2)
    void appliesInitialMigration() {
        assertEquals(1L, jdbcTemplate.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE version = '1' AND success",
                Long.class));
    }

    @Test
    @Order(3)
    void initializesProductionSchemaWithoutInstallingFixtureOrUserData() {
        assertEquals(1L, jdbcTemplate.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE version = '4' AND success",
                Long.class));
        for (String table : List.of("catalog_item", "provider_mapping", "market_snapshot",
                "market_history", "sync_workflow", "sync_attempt", "character_profile",
                "character_profession", "inventory_entry", "character_goal", "profession_recipe",
                "recipe_material", "reference_correction", "profession_reference",
                "market_watchlist")) {
            assertEquals(0L, jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM " + table, Long.class), table + " should start empty");
        }
    }

    @Test
    @Order(4)
    void reportsEmptyDataAndUnavailableMarketBeforeSynchronization() throws IOException, InterruptedException {
        for (String path : List.of(
                "/api/v1/catalog/items",
                "/api/v1/catalog/recipes",
                "/api/v1/markets/watchlist",
                "/api/v1/sync/status",
                "/api/v1/sync/attempts",
                "/api/v1/reference/professions")) {
            HttpResponse<String> response = httpClient.send(
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + serverPort + path))
                            .GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, response.statusCode(), path);
            assertEquals("[]", response.body(), path);
        }

        HttpResponse<String> market = httpClient.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + serverPort + "/api/v1/markets/2770"))
                        .GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(404, market.statusCode());
        assertTrue(market.body().contains("\"title\":\"MARKET_UNAVAILABLE\""));

        CsrfCredentials csrf = getCsrfCredentials(allowedOrigin());
        HttpResponse<String> fixtureRun = httpClient.send(
                HttpRequest.newBuilder(URI.create(
                                "http://127.0.0.1:" + serverPort + "/api/v1/sync/current-market/run"))
                        .header("Origin", allowedOrigin())
                        .header("Cookie", csrf.cookie())
                        .header("X-XSRF-TOKEN", csrf.token())
                        .POST(HttpRequest.BodyPublishers.noBody())
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(404, fixtureRun.statusCode());
    }

    @Sql(scripts = {"/fixtures/cleanup-synthetic-data.sql", "/fixtures/synthetic-data.sql"})
    @Sql(scripts = "/fixtures/cleanup-synthetic-data.sql",
            executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
    @Test
    void servesCatalogMarketAndSyncApis() throws IOException, InterruptedException {
        HttpRequest itemsRequest = HttpRequest.newBuilder(URI.create(
                        "http://127.0.0.1:" + serverPort + "/api/v1/catalog/items?q=Copper"))
                .GET()
                .build();
        HttpResponse<String> items = httpClient.send(itemsRequest, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, items.statusCode());
        assertTrue(items.body().contains("Copper Ore"));

        HttpRequest marketRequest = HttpRequest.newBuilder(URI.create(
                        "http://127.0.0.1:" + serverPort + "/api/v1/markets/2770"))
                .GET()
                .build();
        HttpResponse<String> market = httpClient.send(marketRequest, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, market.statusCode());
        assertTrue(market.body().contains("\"provenance\":\"SYNTHETIC_FIXTURE\""));

        HttpRequest syncRequest = HttpRequest.newBuilder(URI.create(
                        "http://127.0.0.1:" + serverPort + "/api/v1/sync/status"))
                .GET()
                .build();
        HttpResponse<String> sync = httpClient.send(syncRequest, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, sync.statusCode());
        assertTrue(sync.body().contains("\"status\":\"FIXTURE_VERIFIED\""));

        HttpRequest historyRequest = HttpRequest.newBuilder(URI.create(
                        "http://127.0.0.1:" + serverPort + "/api/v1/markets/2770/history"))
                .GET()
                .build();
        HttpResponse<String> history = httpClient.send(historyRequest, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, history.statusCode());
        assertTrue(history.body().contains("\"maximumCopper\":null"));

        HttpRequest watchlistRequest = HttpRequest.newBuilder(URI.create(
                        "http://127.0.0.1:" + serverPort + "/api/v1/markets/watchlist"))
                .GET()
                .build();
        HttpResponse<String> watchlist = httpClient.send(watchlistRequest, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, watchlist.statusCode());
        assertTrue(watchlist.body().contains("Copper Ore"));

        HttpRequest referenceRequest = HttpRequest.newBuilder(URI.create(
                        "http://127.0.0.1:" + serverPort + "/api/v1/reference/professions?profession=Mining"))
                .GET()
                .build();
        HttpResponse<String> reference = httpClient.send(referenceRequest, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, reference.statusCode());
        assertTrue(reference.body().contains("Apprentice Mining"));
        assertTrue(reference.body().contains("\"verificationStatus\":\"UNVERIFIED\""));
    }

    @Sql(scripts = {"/fixtures/cleanup-synthetic-data.sql", "/fixtures/synthetic-data.sql"})
    @Sql(scripts = "/fixtures/cleanup-synthetic-data.sql",
            executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
    @Test
    void persistsCharacterInventoryAndReferenceCorrections() throws IOException, InterruptedException {
        String origin = allowedOrigin();
        CsrfCredentials csrf = getCsrfCredentials(origin);
        HttpRequest createRequest = HttpRequest.newBuilder(URI.create(
                        "http://127.0.0.1:" + serverPort + "/api/v1/characters"))
                .header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .header("Origin", origin)
                .header("Cookie", csrf.cookie())
                .header("X-XSRF-TOKEN", csrf.token())
                .POST(HttpRequest.BodyPublishers.ofString("""
                    {"name":"Fixture Character","professions":[
                      {"profession":"Mining","skillLevel":140,"rankCap":225},
                      {"profession":"Herbalism","skillLevel":141,"rankCap":225}
                    ]}
                    """))
                .build();
        HttpResponse<String> created = httpClient.send(createRequest, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, created.statusCode());
        String idMarker = "\"id\":\"";
        int start = created.body().indexOf(idMarker);
        assertTrue(start >= 0);
        String characterId = created.body().substring(start + idMarker.length(),
                created.body().indexOf("\"", start + idMarker.length()));

        HttpRequest inventoryRequest = HttpRequest.newBuilder(URI.create(
                        "http://127.0.0.1:" + serverPort
                                + "/api/v1/characters/" + characterId + "/inventory/2770"))
                .header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .header("Origin", origin)
                .header("Cookie", csrf.cookie())
                .header("X-XSRF-TOKEN", csrf.token())
                .PUT(HttpRequest.BodyPublishers.ofString("{\"quantity\":42}"))
                .build();
        HttpResponse<String> inventory = httpClient.send(inventoryRequest, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, inventory.statusCode());
        assertTrue(inventory.body().contains("\"quantity\":42"));

        HttpRequest correctionRequest = HttpRequest.newBuilder(URI.create(
                        "http://127.0.0.1:" + serverPort + "/api/v1/reference/corrections"))
                .header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .header("Origin", origin)
                .header("Cookie", csrf.cookie())
                .header("X-XSRF-TOKEN", csrf.token())
                .PUT(HttpRequest.BodyPublishers.ofString("""
                    {"subjectType":"recipe","subjectKey":"MINE_SMELT_COPPER",
                     "fieldName":"learnedSkill","correctedValue":"1",
                     "evidenceNote":"Synthetic persistence regression",
                     "verificationStatus":"UNVERIFIED"}
                    """))
                .build();
        HttpResponse<String> correction = httpClient.send(correctionRequest, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, correction.statusCode());
        assertTrue(correction.body().contains("\"precedence\":\"MANUAL\""));
    }

    @Sql(scripts = {"/fixtures/cleanup-synthetic-data.sql", "/fixtures/synthetic-data.sql"})
    @Sql(scripts = "/fixtures/cleanup-synthetic-data.sql",
            executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
    @Test
    void bulkInventoryFailureDoesNotLeaveEarlierUpdates() throws IOException, InterruptedException {
        String origin = allowedOrigin();
        CsrfCredentials csrf = getCsrfCredentials(origin);
        HttpRequest createRequest = HttpRequest.newBuilder(URI.create(
                        "http://127.0.0.1:" + serverPort + "/api/v1/characters"))
                .header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .header("Origin", origin)
                .header("Cookie", csrf.cookie())
                .header("X-XSRF-TOKEN", csrf.token())
                .POST(HttpRequest.BodyPublishers.ofString(
                        "{\"name\":\"Bulk Rollback Character\",\"professions\":["
                                + "{\"profession\":\"Mining\",\"skillLevel\":1,\"rankCap\":75}]}"))
                .build();
        HttpResponse<String> created = httpClient.send(
                createRequest, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, created.statusCode());
        String idMarker = "\"id\":\"";
        int start = created.body().indexOf(idMarker);
        assertTrue(start >= 0);
        String characterId = created.body().substring(start + idMarker.length(),
                created.body().indexOf("\"", start + idMarker.length()));

        HttpRequest bulkRequest = HttpRequest.newBuilder(URI.create(
                        "http://127.0.0.1:" + serverPort
                                + "/api/v1/characters/" + characterId + "/inventory"))
                .header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .header("Origin", origin)
                .header("Cookie", csrf.cookie())
                .header("X-XSRF-TOKEN", csrf.token())
                .PUT(HttpRequest.BodyPublishers.ofString("""
                    [
                      {"itemId":2770,"quantity":42},
                      {"itemId":999999,"quantity":10}
                    ]
                    """))
                .build();
        HttpResponse<String> bulk = httpClient.send(
                bulkRequest, HttpResponse.BodyHandlers.ofString());
        assertEquals(400, bulk.statusCode());
        assertTrue(bulk.body().contains("\"title\":\"ITEM_NOT_IN_CATALOG\""));

        HttpRequest characterRequest = HttpRequest.newBuilder(URI.create(
                        "http://127.0.0.1:" + serverPort
                                + "/api/v1/characters/" + characterId))
                .GET()
                .build();
        HttpResponse<String> character = httpClient.send(
                characterRequest, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, character.statusCode());
        assertTrue(character.body().contains("\"inventory\":[]"));

        HttpRequest invalidQuantityRequest = HttpRequest.newBuilder(URI.create(
                        "http://127.0.0.1:" + serverPort
                                + "/api/v1/characters/" + characterId + "/inventory"))
                .header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .header("Origin", origin)
                .header("Cookie", csrf.cookie())
                .header("X-XSRF-TOKEN", csrf.token())
                .PUT(HttpRequest.BodyPublishers.ofString("""
                    [
                      {"itemId":2770,"quantity":42},
                      {"itemId":2840,"quantity":-1}
                    ]
                    """))
                .build();
        HttpResponse<String> invalidQuantity = httpClient.send(
                invalidQuantityRequest, HttpResponse.BodyHandlers.ofString());
        assertEquals(400, invalidQuantity.statusCode());
        assertTrue(invalidQuantity.body().contains("\"title\":\"INVALID_QUANTITY\""));

        HttpResponse<String> afterInvalidQuantity = httpClient.send(characterRequest,
                HttpResponse.BodyHandlers.ofString());
        assertTrue(afterInvalidQuantity.body().contains("\"inventory\":[]"));
    }

    @Sql(scripts = {"/fixtures/cleanup-synthetic-data.sql", "/fixtures/synthetic-data.sql"})
    @Sql(scripts = "/fixtures/cleanup-synthetic-data.sql",
            executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
    @Test
    void inventoryEndpointsPreserveUnknownZeroAndCrossCharacterTotals()
            throws IOException, InterruptedException {
        String origin = allowedOrigin();
        CsrfCredentials csrf = getCsrfCredentials(origin);
        String firstCharacterId = createTestCharacter("CP03 API Unknown", origin, csrf);
        String secondCharacterId = createTestCharacter("CP03 API Recorded", origin, csrf);

        HttpRequest firstUpdate = authorizedJsonRequest(
                "/api/v1/characters/" + firstCharacterId + "/inventory", origin, csrf)
                .PUT(HttpRequest.BodyPublishers.ofString("""
                    [
                      {"itemId":2770,"quantity":null},
                      {"itemId":2840,"quantity":0}
                    ]
                    """))
                .build();
        HttpRequest secondUpdate = authorizedJsonRequest(
                "/api/v1/characters/" + secondCharacterId + "/inventory", origin, csrf)
                .PUT(HttpRequest.BodyPublishers.ofString("""
                    [
                      {"itemId":2770,"quantity":0},
                      {"itemId":2840,"quantity":7}
                    ]
                    """))
                .build();
        assertEquals(200, httpClient.send(firstUpdate, HttpResponse.BodyHandlers.ofString()).statusCode());
        assertEquals(200, httpClient.send(secondUpdate, HttpResponse.BodyHandlers.ofString()).statusCode());

        HttpRequest firstRead = HttpRequest.newBuilder(URI.create(
                        "http://127.0.0.1:" + serverPort
                                + "/api/v1/characters/" + firstCharacterId))
                .GET().build();
        HttpResponse<String> first = httpClient.send(firstRead, HttpResponse.BodyHandlers.ofString());
        assertTrue(first.body().contains(
                "\"itemId\":2770,\"name\":\"Copper Ore\",\"quantity\":null"));
        assertTrue(first.body().contains(
                "\"itemId\":2840,\"name\":\"Copper Bar\",\"quantity\":0"));
        assertTrue(first.body().contains("\"updatedAt\":"));

        HttpRequest totalsRead = HttpRequest.newBuilder(URI.create(
                        "http://127.0.0.1:" + serverPort + "/api/v1/inventory/totals"))
                .GET().build();
        HttpResponse<String> totals = httpClient.send(
                totalsRead, HttpResponse.BodyHandlers.ofString());
        assertTrue(totals.body().contains(
                "\"itemId\":2770,\"name\":\"Copper Ore\",\"characterCount\":2,"
                        + "\"recordedTotal\":0,\"hasUnknown\":true"));
        assertTrue(totals.body().contains(
                "\"itemId\":2840,\"name\":\"Copper Bar\",\"characterCount\":2,"
                        + "\"recordedTotal\":7,\"hasUnknown\":false"));
    }

    @Test
    void doesNotConfigureUserManagement() {
        assertTrue(applicationContext.getBeansOfType(UserDetailsService.class).isEmpty());
    }

    @Test
    void keepsBrowserSecurityTestEndpointsDisabledOutsideTheirTestProfile()
            throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(
                        "http://127.0.0.1:" + serverPort + "/api/test-security/csrf"))
                .GET()
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        assertEquals(404, response.statusCode());
    }

    @Test
    void returnsServerGeneratedCorrelationIdForApiRequests() throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + serverPort + "/"))
                .header("X-Correlation-ID", "caller-supplied-value")
                .GET()
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        assertEquals(404, response.statusCode());
        String correlationId = response.headers().firstValue("X-Correlation-ID").orElse(null);
        assertNotNull(correlationId);
        assertNotEquals("caller-supplied-value", correlationId);
        UUID.fromString(correlationId);
        assertTrue(response.headers().firstValue("Content-Type").orElse("")
                .startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE));
        assertTrue(response.body().contains("\"instance\":\"/\""));
        assertTrue(response.body().contains("\"correlationId\":\"" + correlationId + "\""));
    }

    @Test
    void returnsValidationErrorsWithoutRejectedValues() throws IOException, InterruptedException {
        CsrfCredentials csrf = getCsrfCredentials(allowedOrigin());
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + serverPort + "/test-errors"))
                .header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .header("Origin", allowedOrigin())
                .header("Cookie", csrf.cookie())
                .header("X-XSRF-TOKEN", csrf.token())
                .POST(HttpRequest.BodyPublishers.ofString("{\"name\":\"private-rejected-value\"}"))
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        assertEquals(400, response.statusCode());
        assertTrue(response.headers().firstValue("Content-Type").orElse("")
                .startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE));
        String correlationId = response.headers().firstValue("X-Correlation-ID").orElse(null);
        assertNotNull(correlationId);
        assertTrue(response.body().contains("\"correlationId\":\"" + correlationId + "\""));
        assertTrue(response.body().contains("\"instance\":\"/test-errors\""));
        assertTrue(response.body().contains("\"field\":\"name\""));
        assertTrue(response.body().contains("\"message\":\"Value length is outside the allowed range.\""));
        assertFalse(response.body().contains("\"rejectedValue\""));
        assertFalse(response.body().contains("private-rejected-value"));
    }

    @Test
    void sanitizesUnexpectedErrorsAndReturnsCorrelationId() throws IOException, InterruptedException {
        Logger logger = (Logger) LoggerFactory.getLogger("com.wowcompanion.api.ApiExceptionHandler");
        Level previousLevel = logger.getLevel();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        HttpResponse<String> response;
        try {
            logger.setLevel(Level.ERROR);
            HttpRequest request = HttpRequest.newBuilder(
                            URI.create("http://127.0.0.1:" + serverPort + "/test-errors/unexpected"))
                    .GET()
                    .build();
            response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(previousLevel);
            appender.stop();
        }

        String correlationId = response.headers().firstValue("X-Correlation-ID").orElse(null);
        assertEquals(500, response.statusCode());
        assertNotNull(correlationId);
        assertTrue(response.headers().firstValue("Content-Type").orElse("")
                .startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE));
        assertTrue(response.body().contains("\"status\":500"));
        assertTrue(response.body().contains("\"instance\":\"/test-errors/unexpected\""));
        assertTrue(response.body().contains("\"correlationId\":\"" + correlationId + "\""));
        assertTrue(response.body().contains("An unexpected server error occurred."));
        assertFalse(response.body().contains("synthetic-password"));
        assertFalse(response.body().contains("synthetic-access-token"));
        assertFalse(response.body().contains("synthetic-url-token"));
        assertFalse(response.body().contains("provider.example"));
        assertFalse(response.body().contains("access_token"));
        assertFalse(response.body().contains("synthetic-provider-body"));

        assertEquals(1, appender.list.size());
        ILoggingEvent logEvent = appender.list.getFirst();
        String logMessage = logEvent.getFormattedMessage();
        assertTrue(logMessage.contains("IllegalStateException"));
        assertTrue(logMessage.contains("IllegalArgumentException"));
        assertTrue(logMessage.contains("ErrorRoutes#fail"));
        assertFalse(logMessage.contains("synthetic-password"));
        assertFalse(logMessage.contains("synthetic-access-token"));
        assertFalse(logMessage.contains("synthetic-url-token"));
        assertFalse(logMessage.contains("provider.example"));
        assertFalse(logMessage.contains("access_token"));
        assertFalse(logMessage.contains("synthetic-provider-body"));
        assertNull(logEvent.getThrowableProxy());
    }

    @Test
    void returnsFieldErrorsForInvalidMethodParameters() throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(
                        "http://127.0.0.1:" + serverPort + "/test-errors/parameter?count=0"))
                .GET()
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        assertEquals(400, response.statusCode());
        assertTrue(response.headers().firstValue("Content-Type").orElse("")
                .startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE));
        String correlationId = response.headers().firstValue("X-Correlation-ID").orElse(null);
        assertNotNull(correlationId);
        assertTrue(response.body().contains("\"correlationId\":\"" + correlationId + "\""));
        assertTrue(response.body().contains("\"field\":\"count\""));
        assertTrue(response.body().contains("\"message\":\"Value is below the allowed minimum.\""));
        assertFalse(response.body().contains("count=0"));
    }

    @Test
    void exposesHealthInfoAndMetricsWithoutHealthDetails() throws IOException, InterruptedException {
        HttpResponse<String> health = getManagementEndpoint("/actuator/health");
        HttpResponse<String> info = getManagementEndpoint("/actuator/info");
        HttpResponse<String> metrics = getManagementEndpoint("/actuator/metrics");

        assertEquals(200, health.statusCode());
        assertTrue(health.body().contains("\"status\":\"UP\""));
        assertFalse(health.body().contains("\"components\""));
        assertEquals(200, info.statusCode());
        assertTrue(info.body().contains("\"version\":\"0.1.0-SNAPSHOT\""));
        assertEquals(200, metrics.statusCode());
        assertTrue(metrics.body().contains("\"names\""));
    }

    @Test
    void acceptsValidCsrfTokenFromTheConfiguredBrowserOrigin() throws IOException, InterruptedException {
        String origin = allowedOrigin();
        CsrfCredentials csrf = getCsrfCredentials(origin);
        HttpResponse<String> response = postTestWrite(origin, csrf);

        assertEquals(200, response.statusCode());
    }

    @Test
    void rejectsStateChangingRequestWithoutCsrfToken() throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + serverPort + "/test-security/write"))
                .header("Origin", allowedOrigin())
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        assertForbiddenProblem(response);
    }

    @Test
    void rejectsStateChangingRequestWithInvalidCsrfToken() throws IOException, InterruptedException {
        String origin = allowedOrigin();
        CsrfCredentials csrf = getCsrfCredentials(origin);
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + serverPort + "/test-security/write"))
                .header("Origin", origin)
                .header("Cookie", csrf.cookie())
                .header("X-XSRF-TOKEN", "invalid-token")
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        assertForbiddenProblem(response);
    }

    @Test
    void rejectsStateChangingRequestFromDisallowedOrigin() throws IOException, InterruptedException {
        CsrfCredentials csrf = getCsrfCredentials(allowedOrigin());
        HttpResponse<String> response = postTestWrite("https://attacker.example", csrf);

        assertForbiddenProblem(response);
    }

    @Test
    void rejectsStateChangingRequestWithoutOrigin() throws IOException, InterruptedException {
        CsrfCredentials csrf = getCsrfCredentials(allowedOrigin());
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + serverPort + "/test-security/write"))
                .header("Cookie", csrf.cookie())
                .header("X-XSRF-TOKEN", csrf.token())
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        assertForbiddenProblem(response);
    }

    private CsrfCredentials getCsrfCredentials(String origin) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + serverPort + "/test-security/csrf"))
                .header("Origin", origin)
                .GET()
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        assertEquals(200, response.statusCode());
        String csrfSetCookie = response.headers().allValues("Set-Cookie").stream()
                .filter(value -> value.startsWith("XSRF-TOKEN="))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Expected the Angular CSRF cookie."));
        assertTrue(csrfSetCookie.contains("Path=/"));
        assertTrue(csrfSetCookie.contains("SameSite=Strict"));
        assertFalse(csrfSetCookie.contains("HttpOnly"));
        assertFalse(response.headers().allValues("Set-Cookie").stream()
                .anyMatch(value -> value.startsWith("JSESSIONID=")));
        String cookie = csrfSetCookie
                .split(";", 2)[0];
        return new CsrfCredentials(cookie, cookie.substring("XSRF-TOKEN=".length()));
    }

    private String createTestCharacter(String name, String origin, CsrfCredentials csrf)
            throws IOException, InterruptedException {
        HttpRequest request = authorizedJsonRequest("/api/v1/characters", origin, csrf)
                .POST(HttpRequest.BodyPublishers.ofString("""
                    {"name":"%s","professions":[
                      {"profession":"Mining","skillLevel":1,"rankCap":75}
                    ]}
                    """.formatted(name)))
                .build();
        HttpResponse<String> response = httpClient.send(
                request, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode());
        String marker = "\"id\":\"";
        int start = response.body().indexOf(marker);
        assertTrue(start >= 0);
        int valueStart = start + marker.length();
        return response.body().substring(valueStart, response.body().indexOf("\"", valueStart));
    }

    private HttpRequest.Builder authorizedJsonRequest(
            String path, String origin, CsrfCredentials csrf) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + serverPort + path))
                .header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .header("Origin", origin)
                .header("Cookie", csrf.cookie())
                .header("X-XSRF-TOKEN", csrf.token());
    }

    private HttpResponse<String> postTestWrite(String origin, CsrfCredentials csrf)
            throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + serverPort + "/test-security/write"))
                .header("Origin", origin)
                .header("Cookie", csrf.cookie())
                .header("X-XSRF-TOKEN", csrf.token())
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
        return httpClient.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private void assertForbiddenProblem(HttpResponse<String> response) {
        assertEquals(403, response.statusCode());
        assertTrue(response.headers().firstValue("Content-Type").orElse("")
                .startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE));
        String correlationId = response.headers().firstValue("X-Correlation-ID").orElse(null);
        assertNotNull(correlationId);
        assertTrue(response.body().contains("\"status\":403"));
        assertTrue(response.body().contains("\"correlationId\":\"" + correlationId + "\""));
    }

    private String allowedOrigin() {
        boolean productionProfile = Arrays.asList(environment.getActiveProfiles()).contains("prod");
        if (!productionProfile && !securityProperties.developmentProxyOrigins().isEmpty()) {
            return securityProperties.developmentProxyOrigins().getFirst();
        }
        return "http://127.0.0.1:" + serverPort;
    }

    private HttpResponse<String> getManagementEndpoint(String path) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + managementPort + path))
                .GET()
                .build();
        return httpClient.send(request, HttpResponse.BodyHandlers.ofString());
    }

    @RestController
    @RequestMapping("/test-errors")
    static class ErrorRoutes {
        @PostMapping
        void validate(@Valid @RequestBody TestRequest body) { }

        @GetMapping("/parameter")
        void validateParameter(@RequestParam("count") @Min(1) int count) { }

        @GetMapping("/unexpected")
        void fail() {
            throw new IllegalStateException(
                    "password=synthetic-password authorization=Bearer synthetic-access-token "
                            + "url=https://provider.example/items?access_token=synthetic-url-token "
                            + "body={\"payload\":\"synthetic-provider-body\"}",
                    new IllegalArgumentException("synthetic-provider-body in nested cause"));
        }
    }

    @RestController
    @RequestMapping("/test-security")
    static class SecurityRoutes {
        @GetMapping("/csrf")
        void csrf() { }

        @PostMapping("/write")
        void write() { }
    }

    private record TestRequest(@Size(max = 2) String name) { }

    private record CsrfCredentials(String cookie, String token) { }
}
