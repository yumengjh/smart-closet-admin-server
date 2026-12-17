package com.yumg.starter.modules.integrations.closet.application;

import com.yumg.starter.common.api.ApiException;
import com.yumg.starter.modules.auth.infrastructure.UserRepository;
import com.yumg.starter.modules.integrations.closet.api.dto.ClosetAnnouncementRequests;
import com.yumg.starter.modules.integrations.closet.infrastructure.ClosetManagementClient;
import com.yumg.starter.modules.integrations.closet.infrastructure.ClosetRequestSigner;
import com.yumg.starter.modules.security.application.AuditService;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Relays Fish Closet announcements. Closet stores and validates them; this platform pages the list 0-based, adds the signed-in
 * administrator's display name as {@code X-Closet-Operator} on writes, and audits each change with ids, field names and states
 * only, never the title, summary, body, button text or tester names.
 */
@Service
@ConditionalOnProperty(prefix = "app.integrations.closet", name = "enabled", havingValue = "true")
public class ClosetAnnouncementService {
    static final String BASE = "/announcements";
    static final String OPERATOR_HEADER = "X-Closet-Operator";
    private static final Set<String> FILTERS = Set.of("state", "level", "slot", "q");
    private static final Set<String> STATES = Set.of("DRAFT", "TESTING", "SCHEDULED", "LIVE", "ENDED", "WITHDRAWN");
    private static final Set<String> LEVELS = Set.of("INFO", "FEATURE", "EVENT", "IMPORTANT");
    private static final Set<String> SLOTS = Set.of("POPUP", "TOP_BAR", "TODAY_BANNER", "TRY_BANNER", "LOGIN", "INBOX");
    private static final Set<String> TEXT_FIELDS = Set.of("title", "summary", "body", "level");
    private static final Set<String> FIELDS = Set.of("title", "summary", "body", "level", "action", "closable", "weight",
            "startsAtMs", "endsAtMs", "placements", "audience");
    private static final Pattern ID = Pattern.compile("[0-9a-fA-F-]{36}");
    private static final Pattern DAY = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");
    private final ClosetManagementClient client;
    private final AuditService audit;
    private final ObjectMapper mapper;
    private final UserRepository users;
    public ClosetAnnouncementService(ClosetManagementClient client, AuditService audit, ObjectMapper mapper, UserRepository users) {
        this.client = client; this.audit = audit; this.mapper = mapper; this.users = users;
    }

    /** One page in the platform's 0-based {@code PageResponse} shape, plus the state counts for the tabs. */
    public JsonNode list(Map<String, List<String>> query) {
        var upstream = new LinkedHashMap<String, List<String>>();
        for (var entry : query.entrySet()) {
            String key = entry.getKey();
            if (key.equals("page") || key.equals("size")) continue;
            if (!FILTERS.contains(key) || entry.getValue().size() != 1) throw ApiException.invalidParameter();
            String value = entry.getValue().getFirst();
            if (value == null || value.isBlank()) continue;
            if (value.length() > 100) throw ApiException.invalidParameter();
            if (key.equals("state") && !STATES.contains(value)) throw ApiException.invalidParameter();
            if (key.equals("level") && !LEVELS.contains(value)) throw ApiException.invalidParameter();
            if (key.equals("slot") && !SLOTS.contains(value)) throw ApiException.invalidParameter();
            upstream.put(key, List.of(value));
        }
        int page = integer(query, "page", 0, 0, Integer.MAX_VALUE - 1);
        int size = integer(query, "size", 20, 1, 100);
        upstream.put("page", List.of(Integer.toString(page + 1)));
        upstream.put("size", List.of(Integer.toString(size)));
        JsonNode result = client.get(BASE, upstream);
        int responseSize = result.path("size").asInt(size);
        long total = result.path("total").asLong();
        var out = mapper.createObjectNode();
        out.set("items", result.path("items").isArray() ? result.path("items") : mapper.createArrayNode());
        out.put("page", result.path("page").asInt(page + 1) - 1);
        out.put("size", responseSize);
        out.put("totalElements", total);
        out.put("totalPages", responseSize <= 0 ? 0 : (int) ((total + responseSize - 1) / responseSize));
        out.set("counts", result.path("counts").isObject() ? result.path("counts") : mapper.createObjectNode());
        return out;
    }

    public JsonNode get(String id) { requireId(id); return client.get(BASE + "/" + id, Map.of()); }

    public byte[] image(String id) { requireId(id); return client.getBytes(BASE + "/" + id + "/image", Map.of()); }

    public JsonNode stats(String id, Map<String, List<String>> query) {
        requireId(id);
        var upstream = new LinkedHashMap<String, List<String>>();
        for (var entry : query.entrySet()) {
            String key = entry.getKey();
            if (entry.getValue().size() != 1) throw ApiException.invalidParameter();
            String value = entry.getValue().getFirst();
            if (value == null || value.isBlank()) continue;
            switch (key) {
                case "contentVersion" -> { if (!value.matches("\\d{1,6}")) throw ApiException.invalidParameter(); }
                case "from", "to" -> { if (!DAY.matcher(value).matches()) throw ApiException.invalidParameter(); }
                default -> throw ApiException.invalidParameter();
            }
            upstream.put(key, List.of(value));
        }
        return client.get(BASE + "/" + id + "/stats", upstream);
    }

    public JsonNode audienceCount(ClosetAnnouncementRequests.AudienceCount request) {
        if (!request.audience().isObject()) throw ApiException.invalidParameter();
        var body = mapper.createObjectNode();
        body.set("audience", request.audience());
        return client.post(BASE + "/audience-count", body);
    }

    public JsonNode slots() { return client.get(BASE + "/slots", Map.of()); }

    public JsonNode putSlot(String slot, ClosetAnnouncementRequests.Slot request) {
        if (!SLOTS.contains(slot)) throw ApiException.notFound();
        var body = new LinkedHashMap<String, Object>();
        body.put("revision", request.revision()); body.put("enabled", request.enabled());
        body.put("maxItems", request.maxItems()); body.put("defaultFrequency", request.defaultFrequency());
        body.put("note", request.note() == null ? "" : request.note());
        var detail = new LinkedHashMap<String, Object>();
        detail.put("slot", slot); detail.put("enabled", request.enabled());
        return audited("ANNOUNCEMENT_SLOT", slot, detail, () -> client.put(BASE + "/slots/" + slot, body, operator()));
    }

    public JsonNode create(ObjectNode request) {
        ObjectNode body = fields(request, true);
        var detail = new LinkedHashMap<String, Object>();
        detail.put("fields", names(body));
        return audited("ANNOUNCEMENT_CREATE", "new", detail, () -> client.post(BASE, body, operator()));
    }

    public JsonNode edit(String id, ObjectNode request) {
        requireId(id);
        if (!request.hasNonNull("revision") || !request.get("revision").canConvertToLong() || request.get("revision").asLong() < 0)
            throw ApiException.invalidParameter();
        ObjectNode body = fields(request, false);
        body.put("revision", request.get("revision").asLong());
        boolean bump = false;
        if (request.has("bumpContentVersion")) {
            if (!request.get("bumpContentVersion").isBoolean()) throw ApiException.invalidParameter();
            bump = request.get("bumpContentVersion").asBoolean();
        }
        body.put("bumpContentVersion", bump);
        var detail = new LinkedHashMap<String, Object>();
        var changed = new ArrayList<String>(names(body));
        changed.remove("revision"); changed.remove("bumpContentVersion");
        detail.put("fields", changed);
        if (bump) detail.put("bumpContentVersion", true);
        return audited("ANNOUNCEMENT_EDIT", id, detail, () -> client.patch(BASE + "/" + id, body, operator()));
    }

    public JsonNode test(String id, ClosetAnnouncementRequests.Revision request) {
        requireId(id);
        var detail = new LinkedHashMap<String, Object>(); detail.put("state", "TESTING");
        return audited("ANNOUNCEMENT_TEST", id, detail,
                () -> client.post(BASE + "/" + id + "/test", Map.of("revision", request.revision()), operator()));
    }

    public JsonNode publish(String id, ClosetAnnouncementRequests.Revision request) {
        requireId(id);
        var detail = new LinkedHashMap<String, Object>(); detail.put("state", "PUBLISHED");
        return audited("ANNOUNCEMENT_PUBLISH", id, detail,
                () -> client.post(BASE + "/" + id + "/publish", Map.of("revision", request.revision()), operator()));
    }

    public JsonNode withdraw(String id, ClosetAnnouncementRequests.Withdraw request) {
        requireId(id);
        boolean remove = Boolean.TRUE.equals(request.removeFromInbox());
        var body = new LinkedHashMap<String, Object>();
        body.put("revision", request.revision()); body.put("removeFromInbox", remove);
        var detail = new LinkedHashMap<String, Object>();
        detail.put("state", "WITHDRAWN"); detail.put("removeFromInbox", remove);
        return audited("ANNOUNCEMENT_WITHDRAW", id, detail, () -> client.post(BASE + "/" + id + "/withdraw", body, operator()));
    }

    public void delete(String id) {
        requireId(id);
        audited("ANNOUNCEMENT_DELETE", id, new LinkedHashMap<>(), () -> { client.delete(BASE + "/" + id); return null; });
    }

    public JsonNode uploadImage(String id, byte[] bytes, MediaType type) {
        requireId(id);
        var detail = new LinkedHashMap<String, Object>(); detail.put("action", "UPLOAD");
        return audited("ANNOUNCEMENT_IMAGE", id, detail, () -> client.putRaw(BASE + "/" + id + "/image", bytes, type, operator()));
    }

    public JsonNode removeImage(String id) {
        requireId(id);
        var detail = new LinkedHashMap<String, Object>(); detail.put("action", "REMOVE");
        return audited("ANNOUNCEMENT_IMAGE", id, detail, () -> client.deleteWithResponse(BASE + "/" + id + "/image", operator()));
    }

    /** Only known fields, with the types and sizes the editor can produce; the upstream stays the authority on every rule. */
    private ObjectNode fields(ObjectNode request, boolean create) {
        var body = mapper.createObjectNode();
        for (var name : request.propertyNames()) {
            if (name.equals("revision") || name.equals("bumpContentVersion")) { if (create) throw ApiException.invalidParameter(); continue; }
            if (!FIELDS.contains(name)) throw ApiException.invalidParameter();
            JsonNode value = request.get(name);
            switch (name) {
                case "title" -> text(value, 100, false);
                case "summary" -> text(value, 300, true);
                case "body" -> text(value, 6000, true);
                case "level" -> { text(value, 20, false); if (!LEVELS.contains(value.asText())) throw ApiException.invalidParameter(); }
                case "closable" -> { if (!value.isBoolean()) throw ApiException.invalidParameter(); }
                case "weight" -> { if (!value.isIntegralNumber() || value.asInt() < 0 || value.asInt() > 100) throw ApiException.invalidParameter(); }
                case "startsAtMs", "endsAtMs" -> { if (!value.isIntegralNumber() || value.asLong() < 0) throw ApiException.invalidParameter(); }
                case "action" -> { if (!value.isNull() && !value.isObject()) throw ApiException.invalidParameter(); }
                case "placements" -> placements(value);
                case "audience" -> { if (!value.isObject()) throw ApiException.invalidParameter(); }
                default -> throw ApiException.invalidParameter();
            }
            body.set(name, value);
        }
        if (create && !body.hasNonNull("title")) throw ApiException.invalidParameter();
        return body;
    }

    private static void text(JsonNode value, int max, boolean nullable) {
        if (value.isNull() && nullable) return;
        if (!value.isString() || value.asText().length() > max) throw ApiException.invalidParameter();
    }

    private static void placements(JsonNode value) {
        if (!value.isArray() || value.size() > SLOTS.size()) throw ApiException.invalidParameter();
        var seen = new java.util.HashSet<String>();
        for (JsonNode item : value) {
            if (!item.isObject() || !item.path("slot").isString() || !SLOTS.contains(item.get("slot").asText())
                    || !seen.add(item.get("slot").asText())) throw ApiException.invalidParameter();
            JsonNode frequency = item.get("frequency");
            if (frequency != null && !frequency.isNull() && !(frequency.isString()
                    && Set.of("ONCE", "DAILY", "EVERY_OPEN", "UNTIL_CLOSED").contains(frequency.asText()))) throw ApiException.invalidParameter();
        }
    }

    private static List<String> names(ObjectNode body) {
        var out = new ArrayList<String>();
        for (var name : body.propertyNames()) out.add(name);
        return out;
    }

    /** The current administrator's display name, URL-encoded and at most 40 characters; the username when there is none. */
    private Map<String, String> operator() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof Jwt jwt)) return Map.of();
        String username = jwt.getClaimAsString("username");
        if (username == null || username.isBlank()) return Map.of();
        String name = users.findByUsername(username).map(user -> user.getDisplayName()).orElse(username);
        if (name == null || name.isBlank()) name = username;
        name = name.strip();
        if (name.codePointCount(0, name.length()) > 40) name = name.substring(0, name.offsetByCodePoints(0, 40));
        return Map.of(OPERATOR_HEADER, ClosetRequestSigner.encodeComponent(name));
    }

    private <T> T audited(String action, String target, Map<String, Object> detail, Supplier<T> call) {
        try {
            T result = call.get();
            audit.event("CLOSET_" + action, "ClosetAnnouncement", target, "SUCCESS", mapper.writeValueAsString(detail));
            return result;
        } catch (ApiException e) {
            detail.put("errorCode", e.error().name());
            audit.event("CLOSET_" + action, "ClosetAnnouncement", target, "FAILURE", mapper.writeValueAsString(detail));
            throw e;
        } catch (RuntimeException e) {
            detail.put("errorCode", "CLOSET_SERVICE_UNAVAILABLE");
            audit.event("CLOSET_" + action, "ClosetAnnouncement", target, "FAILURE", mapper.writeValueAsString(detail));
            throw ApiException.closetServiceUnavailable();
        }
    }

    private static void requireId(String id) { if (id == null || !ID.matcher(id).matches()) throw ApiException.notFound(); }

    private static int integer(Map<String, List<String>> query, String key, int fallback, int min, int max) {
        if (!query.containsKey(key)) return fallback;
        try {
            var values = query.get(key);
            if (values.size() != 1) throw ApiException.invalidParameter();
            int value = Integer.parseInt(values.getFirst());
            if (value < min || value > max) throw ApiException.invalidParameter();
            return value;
        } catch (NumberFormatException e) { throw ApiException.invalidParameter(); }
    }
}
