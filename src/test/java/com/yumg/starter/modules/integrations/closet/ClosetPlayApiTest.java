package com.yumg.starter.modules.integrations.closet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withNoContent;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.yumg.starter.modules.integrations.closet.infrastructure.ClosetRequestSigner;
import com.yumg.starter.modules.navigation.infrastructure.NavigationMenuRepository;
import com.yumg.starter.modules.rbac.infrastructure.PermissionRepository;
import com.yumg.starter.modules.rbac.infrastructure.RoleRepository;
import com.yumg.starter.modules.security.infrastructure.AuditEventRepository;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.client.RestClient;
import org.springframework.web.context.WebApplicationContext;

/** Mirror play management proxies (design 2026-12-22, section 7). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, properties = {
        "spring.datasource.url=jdbc:sqlite:target/closet-play-api-test.db",
        "app.integrations.closet.enabled=true",
        "app.integrations.closet.key-id=test-key",
        "app.integrations.closet.secret=0123456789abcdef0123456789abcdef",
        "app.integrations.closet.connect-timeout=1s",
        "app.integrations.closet.read-timeout=150ms",
        "app.runtime.component-startup-probe.enabled=false"
})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ClosetPlayApiTest {
    private static final String UPSTREAM = "http://closet.test/api/manage/v1";
    private static final String GATEWAY = "/api/v1/closet";
    private static final String SECRET = "0123456789abcdef0123456789abcdef";
    private static final String PLAY_ID = "11111111-2222-3333-4444-555555555555";
    private static final int LIMIT = 20 * 1024 * 1024;
    private static final String PROMPT = "给人物戴上一顶紫色贝雷帽";
    private static final AtomicInteger clientSequence = new AtomicInteger();

    @DynamicPropertySource static void integrationUrl(DynamicPropertyRegistry registry) {
        registry.add("app.integrations.closet.base-url", () -> "http://closet.test");
    }

    @Autowired WebApplicationContext context;
    @Autowired AuditEventRepository auditEvents;
    @Autowired PermissionRepository permissions;
    @Autowired RoleRepository roles;
    @Autowired NavigationMenuRepository menus;
    @Autowired @Qualifier("closetManagementRestClientBuilder") RestClient.Builder restClientBuilder;
    MockMvc mvc;
    MockRestServiceServer server;

    @BeforeAll void bindMockServer() { server = MockRestServiceServer.bindTo(restClientBuilder).ignoreExpectOrder(true).build(); }
    @BeforeEach void setUp() {
        server.reset();
        String clientIp = "198.51.100." + clientSequence.incrementAndGet();
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity())
                .defaultRequest(get("/").with(request -> { request.setRemoteAddr(clientIp); return request; })).build();
    }

    @Test void permissionsAndTheMenuAreSeededRightAfterCuratedLooks() {
        var codes = java.util.List.of("closet:plays:read", "closet:plays:write");
        for (String code : codes) assertThat(permissions.findByCode(code)).isPresent();
        assertThat(roles.findAllWithPermissions().stream().filter(role -> role.getCode().equals("SUPER_ADMIN"))
                .findFirst().orElseThrow().getPermissions()).extracting(permission -> permission.getCode()).containsAll(codes);
        var plays = menus.findByCode("closet-plays").orElseThrow();
        var looks = menus.findByCode("closet-looks").orElseThrow();
        var poses = menus.findByCode("closet-poses").orElseThrow();
        assertThat(plays.getParentId()).isEqualTo(looks.getParentId());
        assertThat(plays.getSortOrder()).isGreaterThan(looks.getSortOrder()).isLessThan(poses.getSortOrder());
        assertThat(plays.getTitle()).isEqualTo("镜头玩法");
        assertThat(plays.getRoutePath()).isEqualTo("/closet/plays");
        assertThat(plays.getComponentKey()).isEqualTo("closet-plays");
        assertThat(plays.getRequiredPermission()).isEqualTo("closet:plays:read");
    }

    record Route(HttpMethod method, String path, String upstreamQuery, String allowed, String denied, String body, int status) {
        @Override public String toString() { return method + " " + path; }
    }

    static Stream<Route> routes() {
        String play = "/plays/" + PLAY_ID;
        String read = "closet:plays:read";
        String write = "closet:plays:write";
        String other = "closet:looks:write";
        return Stream.of(
                new Route(HttpMethod.GET, "/plays/categories", "", read, other, null, 200),
                new Route(HttpMethod.POST, "/plays/categories", "", write, read, "{\"key\":\"hair\",\"name\":\"发型\"}", 201),
                new Route(HttpMethod.PATCH, "/plays/categories/hair", "", write, read, "{\"enabled\":true}", 200),
                new Route(HttpMethod.DELETE, "/plays/categories/hair", "", write, read, null, 204),
                new Route(HttpMethod.GET, "/plays", "?page=1&size=48", read, other, null, 200),
                new Route(HttpMethod.POST, "/plays", "", write, read,
                        "{\"name\":\"贝雷帽\",\"category\":\"tryon\",\"prompt\":\"" + PROMPT + "\",\"hint\":\"\",\"restoreFace\":true,\"selfPhoto\":false}", 201),
                new Route(HttpMethod.PATCH, play, "", write, read, "{\"status\":\"LISTED\",\"sort\":3,\"startsAtMs\":0,\"endsAtMs\":1798000000000}", 200),
                new Route(HttpMethod.DELETE, play, "", write, read, null, 204),
                new Route(HttpMethod.POST, "/plays/batch", "", write, read, "{\"ids\":[\"" + PLAY_ID + "\"],\"action\":\"LIST\"}", 200),
                new Route(HttpMethod.DELETE, play + "/cover", "", write, read, null, 200),
                new Route(HttpMethod.GET, "/plays/stats", "?days=30", read, other, null, 200));
    }

    @ParameterizedTest @MethodSource("routes")
    void everyRouteChecksItsPermissionAndForwardsSigned(Route route) throws Exception {
        var forbidden = request(route.method(), GATEWAY + route.path()).with(jwtAs(route.denied()));
        if (route.body() != null) forbidden.contentType(MediaType.APPLICATION_JSON).content(route.body());
        mvc.perform(forbidden).andExpect(status().isForbidden());

        var expectation = server.expect(requestTo(UPSTREAM + route.path() + route.upstreamQuery()))
                .andExpect(method(route.method()))
                .andExpect(req -> assertThat(req.getHeaders().getFirst("X-Closet-Signature")).isNotBlank());
        if (route.body() != null) expectation = expectation.andExpect(content().json(route.body()));
        if (route.status() == 204) expectation.andRespond(withNoContent());
        else expectation.andRespond(withSuccess("{\"ok\":true}", MediaType.APPLICATION_JSON));

        var allowed = request(route.method(), GATEWAY + route.path()).with(jwtAs(route.allowed()));
        if (route.body() != null) allowed.contentType(MediaType.APPLICATION_JSON).content(route.body());
        var result = mvc.perform(allowed).andExpect(status().is(route.status()));
        if (route.status() != 204) result.andExpect(jsonPath("$.data.ok").value(true));
        server.verify();
    }

    @Test void listAndStatsConvertPagesAndValidateFilters() throws Exception {
        server.expect(requestTo(UPSTREAM + "/plays?page=2&size=10&status=LISTED&category=hair&q=bob"))
                .andRespond(withSuccess("{\"items\":[],\"total\":0}", MediaType.APPLICATION_JSON));
        mvc.perform(get(GATEWAY + "/plays?page=1&size=10&status=LISTED&category=hair&q=bob").with(jwtAs("closet:plays:read")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(0));
        server.verify();
        server.reset();
        server.expect(requestTo(UPSTREAM + "/plays/stats?days=90"))
                .andRespond(withSuccess("{\"days\":90,\"items\":[]}", MediaType.APPLICATION_JSON));
        mvc.perform(get(GATEWAY + "/plays/stats?days=90").with(jwtAs("closet:plays:read")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.days").value(90));
        server.verify();
        for (String path : java.util.List.of("/plays?status=REMOVED", "/plays?size=101", "/plays?page=-1", "/plays?category=Bad_Key",
                "/plays/stats?days=0", "/plays/stats?days=91", "/plays/stats?days=x", "/plays/not-a-uuid/cover"))
            mvc.perform(get(GATEWAY + path).with(jwtAs("closet:plays:read"))).andExpect(status().isBadRequest());
        server.verify();
    }

    @Test void bodiesAreAllowlistedAndBounded() throws Exception {
        String valid = "\"name\":\"a\",\"category\":\"hair\",\"prompt\":\"p\"";
        for (String bad : java.util.List.of("{" + valid + ",\"status\":\"LISTED\"}",
                "{\"name\":\"a\",\"category\":\"hair\"}",
                "{\"name\":\"a\",\"category\":\"hair\",\"prompt\":\"一\\n二\"}",
                "{\"name\":\"a\",\"category\":\"hair\",\"prompt\":\"" + "长".repeat(2001) + "\"}",
                "{\"name\":\"" + "长".repeat(65) + "\",\"category\":\"hair\",\"prompt\":\"p\"}",
                "{" + valid + ",\"hint\":\"" + "长".repeat(241) + "\"}"))
            mvc.perform(post(GATEWAY + "/plays").with(jwtAs("closet:plays:write")).contentType(MediaType.APPLICATION_JSON).content(bad))
                    .andExpect(status().isBadRequest());
        for (String bad : java.util.List.of("{\"startsAtMs\":-1}", "{\"endsAtMs\":-1}", "{\"status\":\"REMOVED\"}",
                "{\"version\":2}", "{\"prompt\":\"\"}"))
            mvc.perform(request(HttpMethod.PATCH, GATEWAY + "/plays/" + PLAY_ID).with(jwtAs("closet:plays:write"))
                    .contentType(MediaType.APPLICATION_JSON).content(bad)).andExpect(status().isBadRequest());
        String tooMany = "\"" + PLAY_ID + "\",";
        for (String bad : java.util.List.of("{\"ids\":[],\"action\":\"LIST\"}",
                "{\"ids\":[" + tooMany.repeat(200) + "\"" + PLAY_ID + "\"],\"action\":\"LIST\"}",
                "{\"ids\":[\"" + PLAY_ID + "\"],\"action\":\"VERIFY\"}"))
            mvc.perform(post(GATEWAY + "/plays/batch").with(jwtAs("closet:plays:write")).contentType(MediaType.APPLICATION_JSON).content(bad))
                    .andExpect(status().isBadRequest());
        mvc.perform(request(HttpMethod.PATCH, GATEWAY + "/plays/categories/Bad_Key").with(jwtAs("closet:plays:write"))
                .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"x\"}")).andExpect(status().isBadRequest());
        server.verify();
    }

    @Test void coverBytesPassThroughSignedAndRemovalReturnsThePlay() throws Exception {
        String path = "/plays/" + PLAY_ID + "/cover";
        byte[] jpeg = {(byte) 0xff, (byte) 0xd8, (byte) 0xff, (byte) 0xe0, 1, 2, 3};
        mvc.perform(request(HttpMethod.PUT, GATEWAY + path).with(jwtAs("closet:plays:read"))
                .contentType(MediaType.IMAGE_JPEG).content(jpeg)).andExpect(status().isForbidden());
        server.expect(requestTo(UPSTREAM + path)).andExpect(method(HttpMethod.PUT)).andExpect(content().bytes(jpeg))
                .andExpect(req -> assertSigned("PUT", req.getURI().getRawPath(), req.getHeaders(), jpeg))
                .andRespond(withSuccess("{\"hasCover\":true,\"coverVersion\":2}", MediaType.APPLICATION_JSON));
        mvc.perform(request(HttpMethod.PUT, GATEWAY + path).with(jwtAs("closet:plays:write"))
                .contentType(MediaType.IMAGE_JPEG).content(jpeg))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.coverVersion").value(2));
        server.verify();
        mvc.perform(request(HttpMethod.PUT, GATEWAY + path).with(jwtAs("closet:plays:write"))
                .contentType("image/gif").content(jpeg)).andExpect(status().isBadRequest());
        mvc.perform(request(HttpMethod.PUT, GATEWAY + path).with(jwtAs("closet:plays:write"))
                .contentType(MediaType.IMAGE_PNG).content(new byte[LIMIT + 1])).andExpect(status().isPayloadTooLarge());
        server.verify();

        server.reset();
        server.expect(requestTo(UPSTREAM + path)).andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(jpeg, MediaType.IMAGE_JPEG));
        mvc.perform(get(GATEWAY + path).with(jwtAs("closet:plays:read")))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().bytes(jpeg))
                .andExpect(header().string("Cache-Control", "no-store"));
        server.verify();

        server.reset();
        server.expect(requestTo(UPSTREAM + path)).andExpect(method(HttpMethod.DELETE))
                .andExpect(req -> assertSigned("DELETE", req.getURI().getRawPath(), req.getHeaders(), new byte[0]))
                .andRespond(withSuccess("{\"id\":\"" + PLAY_ID + "\",\"hasCover\":false}", MediaType.APPLICATION_JSON));
        mvc.perform(delete(GATEWAY + path).with(jwtAs("closet:plays:write")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.hasCover").value(false));
        server.verify();
        assertThat(auditEvents.findAll()).extracting(e -> e.getAction())
                .contains("CLOSET_PLAY_COVER_UPLOAD", "CLOSET_PLAY_COVER_REMOVE");
    }

    @Test void auditsNeverContainThePromptAndUpstreamConflictsSurface() throws Exception {
        String body = "{\"name\":\"贝雷帽\",\"category\":\"tryon\",\"prompt\":\"" + PROMPT + "\"}";
        server.expect(requestTo(UPSTREAM + "/plays")).andExpect(content().string(org.hamcrest.Matchers.containsString(PROMPT)))
                .andRespond(withSuccess("{\"prompt\":\"" + PROMPT + "\"}", MediaType.APPLICATION_JSON));
        mvc.perform(post(GATEWAY + "/plays").with(jwtAs("closet:plays:write")).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated());
        server.verify();
        server.reset();
        server.expect(requestTo(UPSTREAM + "/plays/" + PLAY_ID))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                        .body("{\"code\":\"PLAY_INVALID\",\"detail\":\"" + PROMPT + "\"}"));
        mvc.perform(request(HttpMethod.PATCH, GATEWAY + "/plays/" + PLAY_ID).with(jwtAs("closet:plays:write"))
                .contentType(MediaType.APPLICATION_JSON).content("{\"prompt\":\"" + PROMPT + "\"}"))
                .andExpect(status().isBadRequest());
        server.verify();
        server.reset();
        server.expect(requestTo(UPSTREAM + "/plays/categories/hair"))
                .andRespond(withStatus(HttpStatus.CONFLICT).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                        .body("{\"code\":\"PLAY_CATEGORY_NOT_EMPTY\",\"detail\":\"分类下还有玩法\"}"));
        mvc.perform(delete(GATEWAY + "/plays/categories/hair").with(jwtAs("closet:plays:write")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.message").value("分类下还有玩法"));
        server.verify();
        var audits = auditEvents.findAll().stream().filter(e -> e.getAction().startsWith("CLOSET_PLAY_")).toList();
        assertThat(audits).extracting(e -> e.getAction()).contains("CLOSET_PLAY_CREATE", "CLOSET_PLAY_EDIT", "CLOSET_PLAY_CATEGORY_REMOVE");
        assertThat(audits).allSatisfy(e -> assertThat(e.getTargetId() + " " + e.getMetadata()).doesNotContain(PROMPT));
    }

    private static void assertSigned(String method, String rawPath, org.springframework.http.HttpHeaders h, byte[] body) {
        var signer = new ClosetRequestSigner();
        String canonical = signer.canonical(method, rawPath, Map.of(), Long.parseLong(h.getFirst("X-Closet-Timestamp")),
                h.getFirst("X-Closet-Nonce"), h.getFirst("X-Operator"), h.getFirst("X-Request-Id"), body);
        assertThat(h.getFirst("X-Closet-Signature")).isEqualTo(signer.sign(canonical, SECRET));
    }

    private static SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor jwtAs(String authority) {
        return SecurityMockMvcRequestPostProcessors.jwt().jwt(jwt -> jwt.claim("username", "admin"))
                .authorities(() -> authority);
    }
}
