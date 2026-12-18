package com.yumg.starter.modules.integrations.closet.application;

import com.yumg.starter.common.api.ApiException;
import com.yumg.starter.modules.integrations.closet.api.dto.ClosetGuestRequests;
import com.yumg.starter.modules.integrations.closet.infrastructure.ClosetManagementClient;
import com.yumg.starter.modules.security.application.AuditService;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Relays the Fish Closet guest experience: switches and limits, showcase accounts, preview and publish, statistics, visit records
 * and IP blocks. Closet owns every rule. This platform checks shapes, audits changes with variants, versions and ids only, and
 * never writes a password, an IP address, a user agent or a block's CIDR into the audit trail.
 */
@Service
@ConditionalOnProperty(prefix = "app.integrations.closet", name = "enabled", havingValue = "true")
public class ClosetGuestService {
    static final String BASE = "/guest";
    private static final Set<String> VARIANTS = Set.of("FEMALE", "MALE", "DEFAULT");
    private static final Set<String> METRICS = Set.of("visitors", "pageViews", "tries", "limited", "registered", "transferred");
    private static final Set<String> DIMS = Set.of("device", "browser", "os", "referrer", "landing", "route");
    private static final Set<String> IP_SORTS = Set.of("requests", "limited");
    private static final Set<String> ENTRY_KEYS = Set.of("try", "renders", "models", "creations");
    private static final Map<String, int[]> LIMIT_RANGES = Map.of("snapshotPerMinute", new int[]{1, 100000}, "mediaPerMinute", new int[]{1, 100000},
            "tryPerMinute", new int[]{1, 100000}, "tryPerDay", new int[]{1, 100000}, "tryGlobalPerDay", new int[]{1, 100000},
            "eventsPerMinute", new int[]{1, 100000}, "tryConcurrency", new int[]{1, 8});
    private static final Set<String> CAP_KEYS = Set.of("garments", "outfits", "renders", "models", "creations");
    private static final Pattern VERSION = Pattern.compile("[0-9a-f]{16}");
    private static final Pattern DRAFT = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    private static final Pattern FILE = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_-]{0,60}\\.(webp|jpg|jpeg|png)");
    private static final Pattern VISITOR = Pattern.compile("[0-9a-fA-F-]{36}");
    private static final Pattern DAY = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");
    private static final Pattern IP_FILTER = Pattern.compile("[0-9a-fA-F:.]{1,45}");
    private final ClosetManagementClient client;
    /** Preview and publish build the snapshot on Closet before answering, so they wait longer (app.integrations.closet.slow-read-timeout). */
    private final ClosetManagementClient slow;
    private final AuditService audit;
    private final ObjectMapper mapper;
    public ClosetGuestService(ClosetManagementClient client,
                              @org.springframework.beans.factory.annotation.Qualifier("closetSlowManagementClient") ClosetManagementClient slow,
                              AuditService audit, ObjectMapper mapper) {
        this.client = client; this.slow = slow; this.audit = audit; this.mapper = mapper;
    }

    public JsonNode settings() { return client.get(BASE + "/settings", Map.of()); }

    /** Full object only: {@code enabledOverride} may be null (restore the deployment default); the three read-only fields are refused. */
    public JsonNode putSettings(ObjectNode request) {
        var body = mapper.createObjectNode();
        for (var name : request.propertyNames()) {
            if (!Set.of("enabledOverride", "entries", "limits", "caps", "rawRetentionDays", "autoPublish").contains(name)) throw ApiException.invalidParameter();
        }
        JsonNode override = request.get("enabledOverride");
        if (override == null || !(override.isNull() || override.isBoolean())) throw ApiException.invalidParameter();
        body.set("enabledOverride", override);
        body.set("entries", exact(request.get("entries"), ENTRY_KEYS, 0, 1));
        body.set("limits", exactRanges(request.get("limits")));
        body.set("caps", exact(request.get("caps"), CAP_KEYS, 0, 500));
        JsonNode days = request.get("rawRetentionDays");
        if (days == null || !days.isIntegralNumber() || days.asInt() < 7 || days.asInt() > 180) throw ApiException.invalidParameter();
        body.set("rawRetentionDays", days);
        JsonNode auto = request.get("autoPublish");
        if (auto == null || !auto.isBoolean()) throw ApiException.invalidParameter();
        body.set("autoPublish", auto);
        var detail = new LinkedHashMap<String, Object>();
        detail.put("enabledOverride", override.isNull() ? "DEFAULT" : override.asText());
        detail.put("autoPublish", auto.asBoolean());
        return audited("GUEST_SETTINGS", "settings", detail, () -> client.put(BASE + "/settings", body));
    }

    public JsonNode showcases() { return client.get(BASE + "/showcases", Map.of()); }

    public JsonNode bind(String variant, ClosetGuestRequests.Bind request) {
        requireVariant(variant);
        if (!Boolean.TRUE.equals(request.rightsConfirmed())) throw ApiException.invalidParameter();
        var body = new LinkedHashMap<String, Object>();
        body.put("username", request.username()); body.put("password", request.password()); body.put("rightsConfirmed", true);
        var detail = new LinkedHashMap<String, Object>(); detail.put("variant", variant);
        return audited("GUEST_BIND", variant, detail, () -> client.put(BASE + "/showcases/" + variant + "/account", body));
    }

    public void unbind(String variant) {
        requireVariant(variant);
        var detail = new LinkedHashMap<String, Object>(); detail.put("variant", variant);
        audited("GUEST_UNBIND", variant, detail, () -> { client.delete(BASE + "/showcases/" + variant + "/account"); return null; });
    }

    public JsonNode preview() {
        return audited("GUEST_PREVIEW", "preview", new LinkedHashMap<>(), () -> slow.post(BASE + "/preview", Map.of()));
    }

    public byte[] previewMedia(String draftId, String file) {
        if (draftId == null || !DRAFT.matcher(draftId).matches() || file == null || !FILE.matcher(file).matches()) throw ApiException.notFound();
        return client.getBytes(BASE + "/preview/" + draftId + "/media/" + file, Map.of());
    }

    public JsonNode publish() {
        return audited("GUEST_PUBLISH", "snapshot", new LinkedHashMap<>(), () -> slow.post(BASE + "/publish", Map.of()));
    }

    public JsonNode snapshots() { return client.get(BASE + "/snapshots", Map.of()); }

    public JsonNode activate(String version) {
        if (version == null || !VERSION.matcher(version).matches()) throw ApiException.notFound();
        var detail = new LinkedHashMap<String, Object>(); detail.put("version", version);
        return audited("GUEST_ACTIVATE", version, detail, () -> client.post(BASE + "/snapshots/" + version + "/activate", Map.of()));
    }

    public JsonNode overview(Map<String, List<String>> query) {
        return client.get(BASE + "/stats/overview", checked(query, Set.of("from", "to"), Map.of()));
    }

    public JsonNode trend(Map<String, List<String>> query) {
        var upstream = checked(query, Set.of("metric", "days"), Map.of("metric", METRICS));
        if (upstream.containsKey("days")) {
            String days = upstream.get("days").getFirst();
            if (!days.matches("\\d{1,3}") || Integer.parseInt(days) < 1 || Integer.parseInt(days) > 180) throw ApiException.invalidParameter();
        }
        return client.get(BASE + "/stats/trend", upstream);
    }

    public JsonNode breakdown(Map<String, List<String>> query) {
        return client.get(BASE + "/stats/breakdown", checked(query, Set.of("dim", "from", "to"), Map.of("dim", DIMS)));
    }

    /** Page numbers are the upstream's own (1-based) here: this is not a platform PageResponse, the upstream shape passes through. */
    public JsonNode visitors(Map<String, List<String>> query) {
        var upstream = checked(query, Set.of("page", "size", "ip"), Map.of());
        paging(upstream, 200);
        if (upstream.containsKey("ip") && !IP_FILTER.matcher(upstream.get("ip").getFirst()).matches()) throw ApiException.invalidParameter();
        return client.get(BASE + "/visitors", upstream);
    }

    public JsonNode visitorEvents(String visitorId) {
        if (visitorId == null || !VISITOR.matcher(visitorId).matches()) throw ApiException.notFound();
        return client.get(BASE + "/visitors/" + visitorId + "/events", Map.of());
    }

    public JsonNode ips(Map<String, List<String>> query) {
        var upstream = checked(query, Set.of("days", "sort", "page", "size"), Map.of("sort", IP_SORTS));
        paging(upstream, 200);
        if (upstream.containsKey("days")) {
            String days = upstream.get("days").getFirst();
            if (!days.matches("\\d{1,3}") || Integer.parseInt(days) < 1 || Integer.parseInt(days) > 180) throw ApiException.invalidParameter();
        }
        return client.get(BASE + "/ips", upstream);
    }

    public JsonNode blocks() { return client.get(BASE + "/blocks", Map.of()); }

    public JsonNode addBlock(ClosetGuestRequests.Block request) {
        var body = new LinkedHashMap<String, Object>();
        body.put("cidr", request.cidr().trim()); body.put("reason", request.reason().trim()); body.put("expiresAtMs", request.expiresAtMs());
        return audited("GUEST_BLOCK_ADD", "block", new LinkedHashMap<>(), () -> client.post(BASE + "/blocks", body));
    }

    public void deleteBlock(String id) {
        if (id == null || !DRAFT.matcher(id).matches()) throw ApiException.notFound();
        audited("GUEST_BLOCK_DELETE", id, new LinkedHashMap<>(), () -> { client.delete(BASE + "/blocks/" + id); return null; });
    }

    private ObjectNode exact(JsonNode value, Set<String> keys, int min, int max) {
        if (value == null || !value.isObject() || value.size() != keys.size()) throw ApiException.invalidParameter();
        var out = mapper.createObjectNode();
        for (String key : keys) {
            JsonNode item = value.get(key);
            if (item == null) throw ApiException.invalidParameter();
            if (max == 1 && min == 0) { if (!item.isBoolean()) throw ApiException.invalidParameter(); }
            else if (!item.isIntegralNumber() || item.asInt() < min || item.asInt() > max) throw ApiException.invalidParameter();
            out.set(key, item);
        }
        return out;
    }

    private ObjectNode exactRanges(JsonNode value) {
        if (value == null || !value.isObject() || value.size() != LIMIT_RANGES.size()) throw ApiException.invalidParameter();
        var out = mapper.createObjectNode();
        for (var range : LIMIT_RANGES.entrySet()) {
            JsonNode item = value.get(range.getKey());
            if (item == null || !item.isIntegralNumber() || item.asInt() < range.getValue()[0] || item.asInt() > range.getValue()[1])
                throw ApiException.invalidParameter();
            out.set(range.getKey(), item);
        }
        return out;
    }

    /** Only the named single-valued parameters; blank values are dropped, dates must be yyyy-MM-dd, enums must be in their set. */
    private static Map<String, List<String>> checked(Map<String, List<String>> query, Set<String> allowed, Map<String, Set<String>> enums) {
        var upstream = new LinkedHashMap<String, List<String>>();
        for (var entry : query.entrySet()) {
            String key = entry.getKey();
            if (!allowed.contains(key) || entry.getValue().size() != 1) throw ApiException.invalidParameter();
            String value = entry.getValue().getFirst();
            if (value == null || value.isBlank()) continue;
            if (value.length() > 64) throw ApiException.invalidParameter();
            if ((key.equals("from") || key.equals("to")) && !DAY.matcher(value).matches()) throw ApiException.invalidParameter();
            if (enums.containsKey(key) && !enums.get(key).contains(value)) throw ApiException.invalidParameter();
            upstream.put(key, List.of(value));
        }
        return upstream;
    }

    private static void paging(Map<String, List<String>> upstream, int maxSize) {
        for (String key : List.of("page", "size")) {
            if (!upstream.containsKey(key)) continue;
            String value = upstream.get(key).getFirst();
            if (!value.matches("\\d{1,6}")) throw ApiException.invalidParameter();
            int number = Integer.parseInt(value);
            if (number < 1 || (key.equals("size") && number > maxSize)) throw ApiException.invalidParameter();
        }
    }

    private static void requireVariant(String variant) { if (!VARIANTS.contains(variant)) throw ApiException.notFound(); }

    private <T> T audited(String action, String target, Map<String, Object> detail, Supplier<T> call) {
        try {
            T result = call.get();
            audit.event("CLOSET_" + action, "ClosetGuest", target, "SUCCESS", mapper.writeValueAsString(detail));
            return result;
        } catch (ApiException e) {
            detail.put("errorCode", e.error().name());
            audit.event("CLOSET_" + action, "ClosetGuest", target, "FAILURE", mapper.writeValueAsString(detail));
            throw e;
        } catch (RuntimeException e) {
            detail.put("errorCode", "CLOSET_SERVICE_UNAVAILABLE");
            audit.event("CLOSET_" + action, "ClosetGuest", target, "FAILURE", mapper.writeValueAsString(detail));
            throw ApiException.closetServiceUnavailable();
        }
    }
}
