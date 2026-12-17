package com.yumg.starter.modules.integrations.closet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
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
import com.yumg.starter.entities.User;
import com.yumg.starter.modules.auth.infrastructure.UserRepository;
import com.yumg.starter.modules.integrations.closet.infrastructure.ClosetRequestSigner;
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

/** Announcement relay against a fake upstream (smart-closet-server docs/design/2026-12-17-公告：投放位置、曝光与阅读统计设计.md §8, §9.2). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, properties = {
        "spring.datasource.url=jdbc:sqlite:target/closet-announcement-api-test.db",
        "app.integrations.closet.enabled=true",
        "app.integrations.closet.key-id=test-key",
        "app.integrations.closet.secret=0123456789abcdef0123456789abcdef",
        "app.integrations.closet.connect-timeout=1s",
        "app.integrations.closet.read-timeout=150ms",
        "app.runtime.component-startup-probe.enabled=false"
})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ClosetAnnouncementApiTest {
    private static final String ROOT = "/api/v1/closet/announcements";
    private static final String UP = "http://closet.test/api/manage/v1/announcements";
    private static final String ID = "00000000-0000-4000-8000-0000000000a1";
    private static final java.util.concurrent.atomic.AtomicInteger clientSequence = new java.util.concurrent.atomic.AtomicInteger();
    @DynamicPropertySource static void integrationUrl(DynamicPropertyRegistry registry) {
        registry.add("app.integrations.closet.base-url", () -> "http://closet.test");
    }

    @Autowired WebApplicationContext context;
    @Autowired AuditEventRepository auditEvents;
    @Autowired PermissionRepository permissions;
    @Autowired RoleRepository roles;
    @Autowired NavigationMenuRepository menus;
    @Autowired UserRepository users;
    @Autowired @Qualifier("closetManagementRestClientBuilder") RestClient.Builder restClientBuilder;
    MockMvc mvc;
    MockRestServiceServer server;
    String operatorHeader;

    @BeforeAll void bindMockServer() { server = MockRestServiceServer.bindTo(restClientBuilder).ignoreExpectOrder(true).build(); }
    @BeforeEach void setUp() {
        server.reset();
        String clientIp = "198.51.100." + clientSequence.incrementAndGet();
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity())
                .defaultRequest(get("/").with(request -> { request.setRemoteAddr(clientIp); return request; })).build();
        User admin = users.findByUsername("admin").orElseGet(() -> users.save(new User("admin", "公告运营 小鱼", "x")));
        operatorHeader = ClosetRequestSigner.encodeComponent(admin.getDisplayName());
    }

    @Test void permissionsAndMenuAreSeededForSuperAdmin() {
        var codes = java.util.List.of("closet:announcement:read", "closet:announcement:write", "closet:announcement:publish");
        for (String code : codes) assertThat(permissions.findByCode(code)).isPresent();
        var menu = menus.findByCode("closet-announcements").orElseThrow();
        assertThat(menu.getRoutePath()).isEqualTo("/closet/announcements");
        assertThat(menu.getComponentKey()).isEqualTo("closet-announcements");
        assertThat(menu.getRequiredPermission()).isEqualTo("closet:announcement:read");
        assertThat(roles.findAllWithPermissions().stream().filter(role -> role.getCode().equals("SUPER_ADMIN"))
                .findFirst().orElseThrow().getPermissions()).extracting(permission -> permission.getCode()).containsAll(codes);
    }

    @Test void listIsZeroBasedFilteredAndPermissionProtected() throws Exception {
        mvc.perform(get(ROOT)).andExpect(status().isUnauthorized());
        mvc.perform(get(ROOT).with(jwtAs("closet:feedback:read"))).andExpect(status().isForbidden());
        server.expect(requestTo(org.hamcrest.Matchers.containsString("/api/manage/v1/announcements?")))
                .andExpect(request -> {
                    String query = request.getURI().getRawQuery();
                    assertThat(query).contains("page=2", "size=10", "state=LIVE", "slot=POPUP", "q=").doesNotContain("level");
                    assertThat(request.getHeaders().getFirst("X-Closet-Signature")).isNotBlank();
                })
                .andRespond(withSuccess("{\"items\":[{\"id\":\"" + ID + "\",\"state\":\"LIVE\",\"stats\":{\"impressionUsers\":3,\"readRate\":null}}],"
                        + "\"total\":21,\"page\":2,\"size\":10,\"counts\":{\"DRAFT\":1,\"TESTING\":0,\"SCHEDULED\":2,\"LIVE\":5,\"ENDED\":3,\"WITHDRAWN\":0}}", MediaType.APPLICATION_JSON));
        mvc.perform(get(ROOT + "?page=1&size=10&state=LIVE&slot=POPUP&level=&q=%E7%BB%B4%E6%8A%A4").with(jwtAs("closet:announcement:read")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.page").value(1)).andExpect(jsonPath("$.data.totalElements").value(21))
                .andExpect(jsonPath("$.data.totalPages").value(3)).andExpect(jsonPath("$.data.items[0].stats.impressionUsers").value(3))
                .andExpect(jsonPath("$.data.counts.LIVE").value(5));
        server.verify();
        for (String bad : java.util.List.of("?state=NOPE", "?slot=BOTTOM", "?username=a", "?size=101", "?page=-1"))
            mvc.perform(get(ROOT + bad).with(jwtAs("closet:announcement:read"))).andExpect(status().isBadRequest());
    }

    @Test void createAndPatchCarryOperatorNameAndAuditWithoutText() throws Exception {
        String create = "{\"title\":\"今晚维护\",\"body\":\"正文内容很长\",\"level\":\"IMPORTANT\",\"closable\":false,\"weight\":10,"
                + "\"startsAtMs\":1,\"endsAtMs\":2,\"placements\":[{\"slot\":\"TOP_BAR\",\"frequency\":\"UNTIL_CLOSED\"},{\"slot\":\"INBOX\",\"frequency\":null}],"
                + "\"action\":{\"text\":\"去看看\",\"url\":\"/try\"},\"audience\":{\"v\":1,\"all\":[{\"type\":\"REGISTERED_DAYS\",\"min\":0,\"max\":7}],\"testers\":[\"alice\"]}}";
        mvc.perform(post(ROOT).with(jwtAs("closet:announcement:read")).contentType(MediaType.APPLICATION_JSON).content(create)).andExpect(status().isForbidden());
        server.expect(requestTo(UP)).andExpect(method(HttpMethod.POST)).andExpect(content().json(create, true))
                .andExpect(request -> assertThat(request.getHeaders().getFirst("X-Closet-Operator")).isEqualTo(operatorHeader))
                .andRespond(withStatus(HttpStatus.CREATED).contentType(MediaType.APPLICATION_JSON).body("{\"id\":\"" + ID + "\",\"revision\":0,\"publishState\":\"DRAFT\"}"));
        mvc.perform(post(ROOT).with(jwtAs("closet:announcement:write")).contentType(MediaType.APPLICATION_JSON).content(create))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.data.id").value(ID));
        server.verify(); server.reset();
        String patch = "{\"revision\":0,\"summary\":null,\"weight\":20,\"bumpContentVersion\":true}";
        server.expect(requestTo(UP + "/" + ID)).andExpect(method(HttpMethod.PATCH)).andExpect(content().json(patch, true))
                .andExpect(header("X-Closet-Operator", operatorHeader))
                .andRespond(withSuccess("{\"id\":\"" + ID + "\",\"revision\":1}", MediaType.APPLICATION_JSON));
        mvc.perform(patch(ROOT + "/" + ID).with(jwtAs("closet:announcement:write")).contentType(MediaType.APPLICATION_JSON).content(patch))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.revision").value(1));
        server.verify();
        var events = announcementEvents();
        assertThat(events).extracting(AuditEvent::getAction).contains("CLOSET_ANNOUNCEMENT_CREATE", "CLOSET_ANNOUNCEMENT_EDIT");
        assertThat(events).anySatisfy(e -> assertThat(e.getMetadata()).contains("weight", "bumpContentVersion"));
        assertThat(events).allSatisfy(e -> assertThat(String.valueOf(e.getMetadata()) + e.getTargetId())
                .doesNotContain("今晚维护", "正文", "去看看", "alice"));
        for (String invalid : java.util.List.of("{}", "{\"title\":\"\u6807\",\"level\":\"LOUD\"}", "{\"title\":\"" + "x".repeat(101) + "\"}",
                "{\"title\":\"a\",\"nope\":1}", "{\"title\":\"a\",\"placements\":[{\"slot\":\"BOTTOM\"}]}",
                "{\"title\":\"a\",\"placements\":[{\"slot\":\"POPUP\"},{\"slot\":\"POPUP\"}]}", "{\"title\":\"a\",\"weight\":101}",
                "{\"title\":\"a\",\"revision\":1}"))
            mvc.perform(post(ROOT).with(jwtAs("closet:announcement:write")).contentType(MediaType.APPLICATION_JSON).content(invalid)).andExpect(status().isBadRequest());
        mvc.perform(patch(ROOT + "/" + ID).with(jwtAs("closet:announcement:write")).contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"a\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test void unknownAudienceConditionsPassThroughUnchanged() throws Exception {
        String body = "{\"audience\":{\"v\":1,\"all\":[{\"type\":\"FUTURE_THING\",\"x\":[1,2]}]}}";
        server.expect(requestTo(UP + "/audience-count")).andExpect(method(HttpMethod.POST)).andExpect(content().json(body, true))
                .andRespond(withSuccess("{\"accounts\":null,\"approximate\":true,\"capped\":true}", MediaType.APPLICATION_JSON));
        mvc.perform(post(ROOT + "/audience-count").with(jwtAs("closet:announcement:read")).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.capped").value(true));
        server.verify();
        mvc.perform(post(ROOT + "/audience-count").with(jwtAs("closet:announcement:read")).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
    }

    @Test void testPublishWithdrawDeleteAndTheirThreePermissionTiers() throws Exception {
        for (String route : java.util.List.of("publish", "withdraw"))
            mvc.perform(post(ROOT + "/" + ID + "/" + route).with(jwtAs("closet:announcement:write")).contentType(MediaType.APPLICATION_JSON).content("{\"revision\":3}"))
                    .andExpect(status().isForbidden());
        mvc.perform(delete(ROOT + "/" + ID).with(jwtAs("closet:announcement:write"))).andExpect(status().isForbidden());
        mvc.perform(post(ROOT + "/" + ID + "/test").with(jwtAs("closet:announcement:publish")).contentType(MediaType.APPLICATION_JSON).content("{\"revision\":3}"))
                .andExpect(status().isForbidden());
        server.expect(requestTo(UP + "/" + ID + "/test")).andExpect(method(HttpMethod.POST)).andExpect(content().json("{\"revision\":3}", true))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                        .body("{\"code\":\"ANNOUNCEMENT_TESTERS_REQUIRED\",\"detail\":\"请先填写测试名单。\"}"));
        server.expect(requestTo(UP + "/" + ID + "/publish")).andExpect(method(HttpMethod.POST)).andExpect(content().json("{\"revision\":3}", true))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                        .body("{\"code\":\"ANNOUNCEMENT_INVALID\",\"detail\":\"结束时间必填。\"}"));
        server.expect(requestTo(UP + "/" + ID + "/withdraw")).andExpect(method(HttpMethod.POST))
                .andExpect(content().json("{\"revision\":4,\"removeFromInbox\":true}", true))
                .andExpect(header("X-Closet-Operator", operatorHeader))
                .andRespond(withSuccess("{\"id\":\"" + ID + "\",\"state\":\"WITHDRAWN\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(UP + "/" + ID)).andExpect(method(HttpMethod.PATCH))
                .andRespond(withStatus(HttpStatus.CONFLICT).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                        .body("{\"code\":\"ANNOUNCEMENT_REVISION_CONFLICT\",\"detail\":\"公告已被别人改过，请刷新后再改。\"}"));
        server.expect(requestTo(UP + "/" + ID)).andExpect(method(HttpMethod.DELETE)).andRespond(withStatus(HttpStatus.NO_CONTENT));
        mvc.perform(post(ROOT + "/" + ID + "/test").with(jwtAs("closet:announcement:write")).contentType(MediaType.APPLICATION_JSON).content("{\"revision\":3}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("请先填写测试名单。"));
        mvc.perform(post(ROOT + "/" + ID + "/publish").with(jwtAs("closet:announcement:publish")).contentType(MediaType.APPLICATION_JSON).content("{\"revision\":3}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("结束时间必填。"));
        mvc.perform(post(ROOT + "/" + ID + "/withdraw").with(jwtAs("closet:announcement:publish")).contentType(MediaType.APPLICATION_JSON).content("{\"revision\":4,\"removeFromInbox\":true}"))
                .andExpect(status().isOk());
        mvc.perform(patch(ROOT + "/" + ID).with(jwtAs("closet:announcement:write")).contentType(MediaType.APPLICATION_JSON).content("{\"revision\":1,\"weight\":1}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.message").value("公告已被别人改过，请刷新后再改。"));
        mvc.perform(delete(ROOT + "/" + ID).with(jwtAs("closet:announcement:publish"))).andExpect(status().isNoContent());
        mvc.perform(delete(ROOT + "/not-an-id").with(jwtAs("closet:announcement:publish"))).andExpect(status().isNotFound());
        server.verify();
        var events = announcementEvents();
        assertThat(events).extracting(AuditEvent::getAction).contains("CLOSET_ANNOUNCEMENT_TEST", "CLOSET_ANNOUNCEMENT_PUBLISH",
                "CLOSET_ANNOUNCEMENT_WITHDRAW", "CLOSET_ANNOUNCEMENT_DELETE");
        assertThat(events).anySatisfy(e -> { assertThat(e.getResult()).isEqualTo("FAILURE"); assertThat(e.getMetadata()).contains("CONFLICT"); });
    }

    @Test void imageUploadUsesRawBytesPreviewAndRemoval() throws Exception {
        byte[] png = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 0, 0};
        server.expect(requestTo(UP + "/" + ID + "/image")).andExpect(method(HttpMethod.PUT)).andExpect(content().bytes(png))
                .andExpect(header("X-Closet-Operator", operatorHeader))
                .andRespond(withSuccess("{\"id\":\"" + ID + "\",\"hasImage\":true}", MediaType.APPLICATION_JSON));
        mvc.perform(request(HttpMethod.PUT, ROOT + "/" + ID + "/image").with(jwtAs("closet:announcement:write")).contentType(MediaType.IMAGE_PNG).content(png))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.hasImage").value(true));
        server.verify(); server.reset();
        server.expect(requestTo(UP + "/" + ID + "/image")).andExpect(method(HttpMethod.GET)).andRespond(withSuccess(png, MediaType.IMAGE_PNG));
        mvc.perform(get(ROOT + "/" + ID + "/image").with(jwtAs("closet:announcement:read"))).andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().bytes(png));
        server.verify(); server.reset();
        server.expect(requestTo(UP + "/" + ID + "/image")).andExpect(method(HttpMethod.DELETE))
                .andRespond(withSuccess("{\"id\":\"" + ID + "\",\"hasImage\":false}", MediaType.APPLICATION_JSON));
        mvc.perform(delete(ROOT + "/" + ID + "/image").with(jwtAs("closet:announcement:write"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.hasImage").value(false));
        server.verify();
        mvc.perform(request(HttpMethod.PUT, ROOT + "/" + ID + "/image").with(jwtAs("closet:announcement:write")).contentType(MediaType.IMAGE_GIF).content(png))
                .andExpect(status().isBadRequest());
        mvc.perform(request(HttpMethod.PUT, ROOT + "/" + ID + "/image").with(jwtAs("closet:announcement:write")).contentType(MediaType.IMAGE_PNG)
                .content(new byte[2 * 1024 * 1024 + 1])).andExpect(status().isPayloadTooLarge());
    }

    @Test void statsSlotsAndSlotConflictAreRelayed() throws Exception {
        server.expect(requestTo(org.hamcrest.Matchers.containsString("/api/manage/v1/announcements/" + ID + "/stats?")))
                .andExpect(request -> assertThat(request.getURI().getRawQuery()).contains("contentVersion=2", "from=2026-12-01", "to=2026-12-17"))
                .andRespond(withSuccess("{\"contentVersion\":2,\"versions\":[1,2],\"totals\":{\"impressions\":5}}", MediaType.APPLICATION_JSON));
        mvc.perform(get(ROOT + "/" + ID + "/stats?contentVersion=2&from=2026-12-01&to=2026-12-17").with(jwtAs("closet:announcement:read")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.versions[1]").value(2));
        mvc.perform(get(ROOT + "/" + ID + "/stats?from=yesterday").with(jwtAs("closet:announcement:read"))).andExpect(status().isBadRequest());
        server.verify(); server.reset();
        server.expect(requestTo(UP + "/slots")).andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"items\":[{\"slot\":\"POPUP\",\"enabled\":true,\"maxItems\":1,\"liveCount\":2}]}", MediaType.APPLICATION_JSON));
        mvc.perform(get(ROOT + "/slots").with(jwtAs("closet:announcement:read"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].liveCount").value(2));
        server.verify(); server.reset();
        String body = "{\"revision\":1,\"enabled\":false,\"maxItems\":2,\"defaultFrequency\":\"DAILY\",\"note\":\"备注\"}";
        server.expect(requestTo(UP + "/slots/TODAY_BANNER")).andExpect(method(HttpMethod.PUT)).andExpect(content().json(body, true))
                .andRespond(withSuccess("{\"slot\":\"TODAY_BANNER\",\"revision\":2}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(UP + "/slots/POPUP")).andExpect(method(HttpMethod.PUT))
                .andRespond(withStatus(HttpStatus.CONFLICT).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                        .body("{\"code\":\"ANNOUNCEMENT_SLOT_CONFLICT\",\"detail\":\"位置设置已变化。\"}"));
        mvc.perform(put(ROOT + "/slots/TODAY_BANNER").with(jwtAs("closet:announcement:read")).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        mvc.perform(put(ROOT + "/slots/TODAY_BANNER").with(jwtAs("closet:announcement:write")).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.revision").value(2));
        mvc.perform(put(ROOT + "/slots/POPUP").with(jwtAs("closet:announcement:write")).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.message").value("位置设置已变化。"));
        mvc.perform(put(ROOT + "/slots/BOTTOM").with(jwtAs("closet:announcement:write")).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isNotFound());
        mvc.perform(put(ROOT + "/slots/POPUP").with(jwtAs("closet:announcement:write")).contentType(MediaType.APPLICATION_JSON)
                .content("{\"revision\":1,\"enabled\":true,\"maxItems\":101,\"defaultFrequency\":\"DAILY\"}")).andExpect(status().isBadRequest());
        server.verify();
        assertThat(announcementEvents()).extracting(AuditEvent::getAction).contains("CLOSET_ANNOUNCEMENT_SLOT");
        assertThat(announcementEvents()).allSatisfy(e -> assertThat(String.valueOf(e.getMetadata())).doesNotContain("备注"));
    }

    private java.util.List<AuditEvent> announcementEvents() {
        return auditEvents.findAll().stream().filter(e -> e.getAction().startsWith("CLOSET_ANNOUNCEMENT_")).toList();
    }

    private static SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor jwtAs(String authority) {
        return SecurityMockMvcRequestPostProcessors.jwt().jwt(jwt -> jwt.claim("username", "admin")).authorities(() -> authority);
    }
}
