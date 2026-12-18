package com.yumg.starter.modules.integrations.closet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.yumg.starter.entities.AuditEvent;
import com.yumg.starter.modules.navigation.infrastructure.NavigationMenuRepository;
import com.yumg.starter.modules.rbac.infrastructure.PermissionRepository;
import com.yumg.starter.modules.rbac.infrastructure.RoleRepository;
import com.yumg.starter.modules.security.infrastructure.AuditEventRepository;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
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

/** Guest experience relay against a fake upstream (plan section 3.6). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, properties = {
        "spring.datasource.url=jdbc:sqlite:target/closet-guest-api-test.db",
        "app.integrations.closet.enabled=true",
        "app.integrations.closet.key-id=test-key",
        "app.integrations.closet.secret=0123456789abcdef0123456789abcdef",
        "app.integrations.closet.connect-timeout=1s",
        "app.integrations.closet.read-timeout=150ms",
        "app.runtime.component-startup-probe.enabled=false"
})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ClosetGuestApiTest {
    private static final String ROOT = "/api/v1/closet/guest";
    private static final String UP = "http://closet.test/api/manage/v1/guest";
        private static final java.util.concurrent.atomic.AtomicInteger clientSequence = new java.util.concurrent.atomic.AtomicInteger();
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
    @Autowired @Qualifier("closetSlowRestClientBuilder") RestClient.Builder slowRestClientBuilder;
    MockRestServiceServer server;
    /** Preview and publish go through the slow client (long read timeout), everything else through the ordinary one. */
    MockRestServiceServer slowServer;

    @BeforeAll void bindMockServer() {
        server = MockRestServiceServer.bindTo(restClientBuilder).ignoreExpectOrder(true).build();
        slowServer = MockRestServiceServer.bindTo(slowRestClientBuilder).ignoreExpectOrder(true).build();
    }
    @BeforeEach void setUp() {
        server.reset();
        slowServer.reset();
        String clientIp = "198.51.100." + clientSequence.incrementAndGet();
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity())
                .defaultRequest(get("/").with(request -> { request.setRemoteAddr(clientIp); return request; })).build();
    }

    private static final String SETTINGS = "{\"enabledOverride\":true,\"entries\":{\"try\":true,\"renders\":true,\"models\":false,\"creations\":true},"
            + "\"limits\":{\"snapshotPerMinute\":60,\"mediaPerMinute\":600,\"tryPerMinute\":6,\"tryPerDay\":60,\"tryGlobalPerDay\":3000,\"eventsPerMinute\":30,\"tryConcurrency\":2},"
            + "\"caps\":{\"garments\":120,\"outfits\":40,\"renders\":30,\"models\":10,\"creations\":30},\"rawRetentionDays\":30,\"autoPublish\":false}";

    @Test void permissionsAndMenuAreSeededForSuperAdmin() {
        var codes = java.util.List.of("closet:guest:read", "closet:guest:write", "closet:guest:publish");
        for (String code : codes) assertThat(permissions.findByCode(code)).isPresent();
        var menu = menus.findByCode("closet-guest").orElseThrow();
        assertThat(menu.getRoutePath()).isEqualTo("/closet/guest");
        assertThat(menu.getComponentKey()).isEqualTo("closet-guest");
        assertThat(menu.getRequiredPermission()).isEqualTo("closet:guest:read");
        assertThat(roles.findAllWithPermissions().stream().filter(role -> role.getCode().equals("SUPER_ADMIN"))
                .findFirst().orElseThrow().getPermissions()).extracting(permission -> permission.getCode()).containsAll(codes);
    }

    @Test void settingsAreReadOnlyForReadersAndPutTheFullObject() throws Exception {
        mvc.perform(get(ROOT + "/settings")).andExpect(status().isUnauthorized());
        server.expect(requestTo(UP + "/settings")).andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"enabled\":false,\"deployDefault\":false,\"clientIpSource\":\"remoteAddr\"}", MediaType.APPLICATION_JSON));
        mvc.perform(get(ROOT + "/settings").with(jwtAs("closet:guest:read"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.clientIpSource").value("remoteAddr"));
        mvc.perform(put(ROOT + "/settings").with(jwtAs("closet:guest:read")).contentType(MediaType.APPLICATION_JSON).content(SETTINGS)).andExpect(status().isForbidden());
        server.verify(); server.reset();
        server.expect(requestTo(UP + "/settings")).andExpect(method(HttpMethod.PUT)).andExpect(content().json(SETTINGS, true))
                .andRespond(withSuccess(SETTINGS, MediaType.APPLICATION_JSON));
        mvc.perform(put(ROOT + "/settings").with(jwtAs("closet:guest:write")).contentType(MediaType.APPLICATION_JSON).content(SETTINGS))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.entries.try").value(true));
        server.verify(); server.reset();
        String restore = SETTINGS.replace("\"enabledOverride\":true", "\"enabledOverride\":null");
        server.expect(requestTo(UP + "/settings")).andExpect(method(HttpMethod.PUT)).andExpect(content().json(restore, true))
                .andRespond(withSuccess(restore, MediaType.APPLICATION_JSON));
        mvc.perform(put(ROOT + "/settings").with(jwtAs("closet:guest:write")).contentType(MediaType.APPLICATION_JSON).content(restore)).andExpect(status().isOk());
        server.verify();
        for (String bad : java.util.List.of(SETTINGS.replace("\"tryConcurrency\":2", "\"tryConcurrency\":9"), SETTINGS.replace("\"rawRetentionDays\":30", "\"rawRetentionDays\":6"),
                SETTINGS.replace("\"garments\":120", "\"garments\":501"), SETTINGS.replace("\"tryPerDay\":60", "\"tryPerDay\":0"),
                SETTINGS.replace("\"autoPublish\":false", "\"autoPublish\":false,\"enabled\":true"), SETTINGS.replace("\"enabledOverride\":true,", ""),
                SETTINGS.replace("\"models\":false,", "")))
            mvc.perform(put(ROOT + "/settings").with(jwtAs("closet:guest:write")).contentType(MediaType.APPLICATION_JSON).content(bad)).andExpect(status().isBadRequest());
        assertThat(guestEvents()).extracting(AuditEvent::getAction).contains("CLOSET_GUEST_SETTINGS");
    }

    @Test void bindingNeverAuditsThePasswordAndAWrongPasswordIsNotAGatewayFailure() throws Exception {
        String body = "{\"username\":\"show-f\",\"password\":\"s3cret-pass-word\",\"rightsConfirmed\":true}";
        server.expect(requestTo(UP + "/showcases/FEMALE/account")).andExpect(method(HttpMethod.PUT)).andExpect(content().json(body, true))
                .andRespond(withSuccess("{\"variant\":\"FEMALE\",\"bound\":true,\"username\":\"show-f\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(UP + "/showcases/MALE/account")).andExpect(method(HttpMethod.PUT))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                        .body("{\"code\":\"GUEST_BAD_CREDENTIALS\",\"detail\":\"账号或密码不正确\"}"));
        server.expect(requestTo(UP + "/showcases/DEFAULT/account")).andExpect(method(HttpMethod.DELETE)).andRespond(withStatus(HttpStatus.NO_CONTENT));
        mvc.perform(put(ROOT + "/showcases/FEMALE/account").with(jwtAs("closet:guest:read")).contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
        mvc.perform(put(ROOT + "/showcases/FEMALE/account").with(jwtAs("closet:guest:write")).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.bound").value(true));
        mvc.perform(put(ROOT + "/showcases/MALE/account").with(jwtAs("closet:guest:write")).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("账号或密码不正确"));
        mvc.perform(delete(ROOT + "/showcases/DEFAULT/account").with(jwtAs("closet:guest:write"))).andExpect(status().isNoContent());
        server.verify();
        mvc.perform(put(ROOT + "/showcases/FEMALE/account").with(jwtAs("closet:guest:write")).contentType(MediaType.APPLICATION_JSON)
                .content(body.replace("true", "false"))).andExpect(status().isBadRequest());
        mvc.perform(put(ROOT + "/showcases/KIDS/account").with(jwtAs("closet:guest:write")).contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isNotFound());
        assertThat(guestEvents()).extracting(AuditEvent::getAction).contains("CLOSET_GUEST_BIND", "CLOSET_GUEST_UNBIND");
        assertThat(guestEvents()).allSatisfy(e -> assertThat(String.valueOf(e.getMetadata()) + e.getTargetId()).doesNotContain("s3cret", "show-f"));
    }

    @Test void previewPublishAndSnapshotsRelayWithPermissionTiers() throws Exception {
        byte[] webp = {'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'E', 'B', 'P'};
        slowServer.expect(requestTo(UP + "/preview")).andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("{\"draftId\":\"d1\",\"checks\":[{\"level\":\"WARN\",\"code\":\"FEW_OUTFITS\"}],\"stats\":{\"images\":3,\"bytes\":9}}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(UP + "/preview/d1/media/g-1a2b3c4d-s.webp")).andExpect(method(HttpMethod.GET)).andRespond(withSuccess(webp, MediaType.parseMediaType("image/webp")));
        slowServer.expect(requestTo(UP + "/publish")).andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.CONFLICT).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                        .body("{\"code\":\"GUEST_PUBLISH_BLOCKED\",\"detail\":\"检查没有通过\",\"checks\":[{\"level\":\"ERROR\",\"code\":\"NO_SHOWCASE\",\"message\":\"还没有绑定展柜账号\"}]}"));
        server.expect(requestTo(UP + "/snapshots")).andExpect(method(HttpMethod.GET)).andRespond(withSuccess("{\"items\":[]}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(UP + "/snapshots/3f9a0c1d2e4b5a69/activate")).andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("{\"version\":\"3f9a0c1d2e4b5a69\",\"active\":true}", MediaType.APPLICATION_JSON));
        mvc.perform(post(ROOT + "/preview").with(jwtAs("closet:guest:read"))).andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andExpect(jsonPath("$.data.draftId").value("d1"));
        mvc.perform(get(ROOT + "/preview/d1/media/g-1a2b3c4d-s.webp").with(jwtAs("closet:guest:read"))).andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().bytes(webp));
        mvc.perform(get(ROOT + "/preview/d1/media/..%2Fx.webp").with(jwtAs("closet:guest:read"))).andExpect(status().is4xxClientError());
        mvc.perform(get(ROOT + "/preview/d1/media/a.txt").with(jwtAs("closet:guest:read"))).andExpect(status().isNotFound());
        mvc.perform(post(ROOT + "/publish").with(jwtAs("closet:guest:write"))).andExpect(status().isForbidden());
        mvc.perform(post(ROOT + "/publish").with(jwtAs("closet:guest:publish"))).andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("检查没有通过")).andExpect(jsonPath("$.violations[0].field").value("NO_SHOWCASE"));
        mvc.perform(get(ROOT + "/snapshots").with(jwtAs("closet:guest:read"))).andExpect(status().isOk());
        mvc.perform(post(ROOT + "/snapshots/3f9a0c1d2e4b5a69/activate").with(jwtAs("closet:guest:write"))).andExpect(status().isForbidden());
        mvc.perform(post(ROOT + "/snapshots/3f9a0c1d2e4b5a69/activate").with(jwtAs("closet:guest:publish"))).andExpect(status().isOk());
        mvc.perform(post(ROOT + "/snapshots/not-a-version/activate").with(jwtAs("closet:guest:publish"))).andExpect(status().isNotFound());
        server.verify();
        slowServer.verify();
        assertThat(guestEvents()).extracting(AuditEvent::getAction).contains("CLOSET_GUEST_PUBLISH", "CLOSET_GUEST_ACTIVATE");
    }

    @Test void statsVisitorsIpsAndBlocksValidateAndStayUncached() throws Exception {
        server.expect(requestTo(org.hamcrest.Matchers.containsString("/api/manage/v1/guest/stats/trend?")))
                .andExpect(request -> assertThat(request.getURI().getRawQuery()).contains("metric=visitors", "days=30"))
                .andRespond(withSuccess("{\"metric\":\"visitors\",\"points\":[]}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(org.hamcrest.Matchers.containsString("/api/manage/v1/guest/stats/overview?")))
                .andExpect(request -> assertThat(request.getURI().getRawQuery()).contains("from=2026-12-01", "to=2026-12-17"))
                .andRespond(withSuccess("{\"visitors\":0,\"conversion\":null}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(org.hamcrest.Matchers.containsString("/api/manage/v1/guest/visitors?")))
                .andExpect(request -> assertThat(request.getURI().getRawQuery()).contains("page=1", "size=50", "ip=203.0.113.9").doesNotContain("username"))
                .andRespond(withSuccess("{\"items\":[],\"total\":0,\"page\":1,\"size\":50}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(UP + "/visitors/00000000-0000-4000-8000-0000000000a1/events")).andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"items\":[]}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(org.hamcrest.Matchers.containsString("/api/manage/v1/guest/ips?")))
                .andExpect(request -> assertThat(request.getURI().getRawQuery()).contains("sort=limited", "days=7"))
                .andRespond(withSuccess("{\"items\":[],\"total\":0,\"page\":1,\"size\":50}", MediaType.APPLICATION_JSON));
        mvc.perform(get(ROOT + "/stats/trend?metric=visitors&days=30").with(jwtAs("closet:guest:read"))).andExpect(status().isOk());
        mvc.perform(get(ROOT + "/stats/overview?from=2026-12-01&to=2026-12-17").with(jwtAs("closet:guest:read"))).andExpect(status().isOk());
        mvc.perform(get(ROOT + "/visitors?page=1&size=50&ip=203.0.113.9").with(jwtAs("closet:guest:read"))).andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")));
        mvc.perform(get(ROOT + "/visitors/00000000-0000-4000-8000-0000000000a1/events").with(jwtAs("closet:guest:read"))).andExpect(status().isOk());
        mvc.perform(get(ROOT + "/ips?days=7&sort=limited").with(jwtAs("closet:guest:read"))).andExpect(status().isOk());
        server.verify();
        for (String bad : java.util.List.of("/stats/trend?metric=money", "/stats/trend?metric=visitors&days=181", "/stats/overview?from=yesterday",
                "/stats/breakdown?dim=username", "/visitors?size=201", "/visitors?ip=a/b", "/visitors?username=a", "/ips?sort=ip"))
            mvc.perform(get(ROOT + bad).with(jwtAs("closet:guest:read"))).andExpect(status().isBadRequest());
        mvc.perform(get(ROOT + "/visitors/not-a-visitor/events").with(jwtAs("closet:guest:read"))).andExpect(status().isNotFound());
    }

    @Test void blocksAreWriteProtectedAndAuditedWithoutTheAddress() throws Exception {
        String body = "{\"cidr\":\"203.0.113.0/24\",\"reason\":\"刷接口\",\"expiresAtMs\":null}";
        server.expect(requestTo(UP + "/blocks")).andExpect(method(HttpMethod.POST)).andExpect(content().json(body, true))
                .andRespond(withStatus(HttpStatus.CREATED).contentType(MediaType.APPLICATION_JSON).body("{\"id\":\"b1\",\"cidr\":\"203.0.113.0/24\"}"));
        server.expect(requestTo(UP + "/blocks")).andExpect(method(HttpMethod.GET)).andRespond(withSuccess("{\"items\":[]}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(UP + "/blocks/b1")).andExpect(method(HttpMethod.DELETE)).andRespond(withStatus(HttpStatus.NO_CONTENT));
        mvc.perform(post(ROOT + "/blocks").with(jwtAs("closet:guest:read")).contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
        mvc.perform(post(ROOT + "/blocks").with(jwtAs("closet:guest:write")).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.data.id").value("b1"));
        mvc.perform(get(ROOT + "/blocks").with(jwtAs("closet:guest:read"))).andExpect(status().isOk());
        mvc.perform(delete(ROOT + "/blocks/b1").with(jwtAs("closet:guest:write"))).andExpect(status().isNoContent());
        server.verify();
        for (String bad : java.util.List.of("{\"cidr\":\"not an ip\",\"reason\":\"x\"}", "{\"cidr\":\"1.2.3.4\",\"reason\":\"\"}",
                "{\"cidr\":\"1.2.3.4\",\"reason\":\"" + "x".repeat(201) + "\"}", "{\"reason\":\"x\"}"))
            mvc.perform(post(ROOT + "/blocks").with(jwtAs("closet:guest:write")).contentType(MediaType.APPLICATION_JSON).content(bad)).andExpect(status().isBadRequest());
        assertThat(guestEvents()).extracting(AuditEvent::getAction).contains("CLOSET_GUEST_BLOCK_ADD", "CLOSET_GUEST_BLOCK_DELETE");
        assertThat(guestEvents()).allSatisfy(e -> assertThat(String.valueOf(e.getMetadata())).doesNotContain("203.0.113", "刷接口"));
    }

    private java.util.List<AuditEvent> guestEvents() {
        return auditEvents.findAll().stream().filter(e -> e.getAction().startsWith("CLOSET_GUEST_")).toList();
    }

    private static SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor jwtAs(String authority) {
        return SecurityMockMvcRequestPostProcessors.jwt().jwt(jwt -> jwt.claim("username", "admin")).authorities(() -> authority);
    }
}
