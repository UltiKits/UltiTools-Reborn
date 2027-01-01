package com.ultikits.ultitools.utils;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.regex.Pattern;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ultikits.ultitools.entities.PluginEntity;
import com.ultikits.ultitools.manager.ModuleApiLevels;

/**
 * The module catalogue of protocol v2, read over {@code /v1/catalogue/*} (plans 22-18 and 22-26,
 * D-27, D-28).
 *
 * <p>The routes, the response envelope {@code {data: ...}} and the version object follow the frozen
 * catalogue REST contract {@value #CONTRACT_VERSION} of UltiCloud (UltiKits/ulticloud {@code main}
 * commit {@code 73f651e7}, {@code packages/contracts/generated/rest-v1/catalogue/1.1.0/}), whose
 * schemas and fixtures the tests read byte for byte. A module is addressed by its identifier; a
 * version names its {@code sizeBytes}, its lower-case {@code sha256}, its {@code apiLevel} (an
 * integer, or {@code null} when unknown) and a {@code download} whose {@code kind} is {@code
 * public} (with an absolute {@code https:} URL), {@code license_required} or {@code withdrawn}.
 * Every kind but {@code public} is not downloadable.
 *
 * <p>A version object that breaks the contract in a field the install relies on -- a {@code sha256}
 * that is not 64 lower-case hex characters, a {@code sizeBytes} below 1, a missing or out-of-range
 * {@code apiLevel}, a missing {@code isLatest} or {@code version}, a public download without a URL --
 * is unusable: the lookup answers nothing, as for an unreadable body, and no download is requested.
 * Keys the client does not read, including keys a later contract may add, are ignored.
 *
 * <p>Only the versions route takes the API-level filter ({@code apiLevel}, {@code minApiLevel});
 * the other routes reject undeclared parameters, so no request carries them. A {@code
 * download.url} is accepted only when it is absolute and stays on the configured base URL's origin
 * (in production {@code https://api.ultikits.com}); a relative path, which the contract never
 * produces, is refused, so a catalogue answer can never send a download elsewhere.
 *
 * @since 6.3.1
 */
final class CatalogueClient {

    /** The route prefix of every catalogue request. */
    static final String MODULES = "/v1/catalogue/modules";
    /** The route naming the newest UltiTools version. */
    static final String FRAMEWORK = "/v1/catalogue/framework";
    /** The catalogue REST contract version this client implements; the vendored lock must name the same. */
    static final String CONTRACT_VERSION = "1.1.0";

    /** The contract's {@code sha256}: 64 lower-case hex characters. */
    private static final Pattern SHA256 = Pattern.compile("^[0-9a-f]{64}$");
    /** The contract's URL rule for icons: an absolute {@code https:} URL without spaces or control characters. */
    private static final Pattern HTTPS_URL = Pattern.compile(
            "^https://[^\\x00-\\x20\\x7F-\\x9F/?#]+([/?#][^\\x00-\\x20\\x7F-\\x9F]*)?$");
    /** The longest URL the contract allows. */
    private static final int MAX_URL_LENGTH = 2048;
    /** The largest {@code sizeBytes} the contract allows (2^53 - 1). */
    private static final long MAX_SIZE_BYTES = 9007199254740991L;
    /** The contract's {@code apiLevel} range. */
    private static final int MIN_API_LEVEL = 1;
    private static final int MAX_API_LEVEL = 99999;
    /** Five worst-case changelogs fit within the HTTP reader's unchanged 4 MiB limit. */
    private static final int VERSION_PAGE_SIZE = 5;
    /** The catalogue contract's maximum page number. */
    private static final int MAX_VERSION_PAGE = 1_000_000;

    private CatalogueClient() {
    }

    /**
     * One version of one module, as the catalogue describes it.
     *
     * @since 6.3.1
     */
    static final class Version {
        private final String version;
        private final boolean latest;
        private final String sha256;
        private final long sizeBytes;
        private final Integer apiLevel;
        private final String downloadKind;
        private final String downloadUrl;

        private Version(String version, boolean latest, String sha256, long sizeBytes, Integer apiLevel,
                        String downloadKind, String downloadUrl) {
            this.version = version;
            this.latest = latest;
            this.sha256 = sha256;
            this.sizeBytes = sizeBytes;
            this.apiLevel = apiLevel;
            this.downloadKind = downloadKind;
            this.downloadUrl = downloadUrl;
        }

        /** @return the version string */
        String version() {
            return version;
        }

        /** @return whether the catalogue marks it as the module's newest version */
        boolean latest() {
            return latest;
        }

        /** @return the {@code sha256}: 64 lower-case hex characters, as the contract requires */
        String sha256() {
            return sha256;
        }

        /** @return the {@code sizeBytes}: at least 1, as the contract requires */
        long sizeBytes() {
            return sizeBytes;
        }

        /** @return the integer {@code apiLevel}, or {@code null} when the catalogue named none */
        Integer apiLevel() {
            return apiLevel;
        }

        /** @return the {@code download.kind}: {@code public}, {@code license_required}, {@code withdrawn} or a later one */
        String downloadKind() {
            return downloadKind;
        }

        /** @return the {@code download.url} as written, or {@code null} when there is none */
        String downloadUrl() {
            return downloadUrl;
        }

        /** @return whether this version offers a public download */
        boolean downloadable() {
            return "public".equals(downloadKind) && downloadUrl != null && !downloadUrl.trim().isEmpty();
        }
    }

    /**
     * The contract's {@code :moduleRef} for a module: its identifier (lower-case letter first,
     * segments separated by a single {@code .} or {@code -}, 1 to 64 characters), as {@link
     * ModuleIds#of(String)} derives it. The framework never addresses a module by its ULID.
     *
     * @param identifyString a module's identify-string
     * @return the segment the catalogue addresses it by, or {@code null} when it cannot be one
     */
    static String moduleRef(String identifyString) {
        return ModuleIds.of(identifyString);
    }

    /**
     * Reads one module.
     *
     * @param identifyString the module's identify-string
     * @return the module, or {@code null} when the catalogue does not know it or the answer is unusable
     */
    static PluginEntity module(String identifyString) {
        return lookupModule(identifyString).value();
    }

    /** Keep a confirmed absence distinct from an unusable answer for change requests. */
    record Detail<T>(T value, boolean missing) {
        T require(String version) {
            if (value == null) {
                throw new LookupFailure(missing, version);
            }
            return value;
        }
    }

    static final class LookupFailure extends RuntimeException {
        final boolean missing;
        final String version;

        LookupFailure(boolean missing, String version) {
            this.missing = missing;
            this.version = version;
        }
    }

    static Detail<PluginEntity> lookupModule(String identifyString) {
        String ref = moduleRef(identifyString);
        if (ref == null) {
            return new Detail<>(null, false);
        }
        CatalogueHttp.Json answer = CatalogueHttp.getJson(MODULES + "/" + ref);
        JsonObject card = dataObject(answer);
        return new Detail<>(card == null ? null : toEntity(card), isMissing(answer));
    }

    /**
     * Reads one page of the catalogue.
     *
     * @param page     the page number, from 1
     * @param pageSize the page size
     * @return the modules of that page; empty for every failure, as the public list contract says
     */
    static List<PluginEntity> list(int page, int pageSize) {
        List<PluginEntity> entities = new ArrayList<>();
        CatalogueHttp.Json answer = CatalogueHttp.getJson(MODULES + "?page=" + page + "&pageSize=" + pageSize);
        JsonArray items = itemsOf(answer);
        if (items == null) {
            return entities;
        }
        for (JsonElement item : items) {
            if (item.isJsonObject()) {
                entities.add(toEntity(item.getAsJsonObject()));
            }
        }
        return entities;
    }

    /** Reads one page of a search, and says why when there is none. */
    static ModuleListings.Answer<ModuleListings.Page> search(String text, ModuleListings.Sort sort, int page, int pageSize) {
        String query = text.isBlank() ? "" : "&q=" + encodeSegment(text.strip());
        CatalogueHttp.Json answer = CatalogueHttp.getJson(MODULES + "?page=" + page + "&pageSize=" + pageSize
                + "&sort=" + sort.id() + query);
        ModuleListings.Answer<ModuleListings.Page> problem = problem(answer);
        if (problem != null) {
            return problem;
        }
        JsonArray items = itemsOf(answer);
        BigDecimal total = items == null ? null : integer(dataObject(answer).get("total"));
        if (total == null || total.signum() < 0 || items.size() > pageSize) {
            return ModuleListings.Answer.failed(ModuleListings.Problem.UNREADABLE);
        }
        List<ModuleListings.Module> modules = new ArrayList<>();
        for (JsonElement item : items) {
            ModuleListings.Module module = item.isJsonObject() ? listed(item.getAsJsonObject()) : null;
            if (module == null) {
                return ModuleListings.Answer.failed(ModuleListings.Problem.UNREADABLE);
            }
            modules.add(module);
        }
        return ModuleListings.Answer.of(new ModuleListings.Page(modules,
                (int) clamp(total, Integer.MAX_VALUE)));
    }

    /** Reads one module's card without its versions, and says why when there is none. */
    static ModuleListings.Answer<ModuleListings.Details> card(String identifyString) {
        String ref = moduleRef(identifyString);
        if (ref == null) {
            return ModuleListings.Answer.failed(ModuleListings.Problem.MISSING);
        }
        CatalogueHttp.Json answer = CatalogueHttp.getJson(MODULES + "/" + ref);
        ModuleListings.Answer<ModuleListings.Details> problem = problem(answer);
        if (problem != null) {
            return problem;
        }
        JsonObject card = dataObject(answer);
        ModuleListings.Module module = card == null ? null : listed(card);
        if (module == null) {
            return ModuleListings.Answer.failed(ModuleListings.Problem.UNREADABLE);
        }
        String description = string(card, "description");
        return ModuleListings.Answer.of(new ModuleListings.Details(module,
                description == null ? module.summary() : description, List.of()));
    }

    /** Reads the names of one module's installable versions, and says why when there are none to read. */
    static ModuleListings.Answer<List<String>> versionNames(String identifyString, int level) {
        List<Version> versions = new ArrayList<>();
        AtomicReference<CatalogueHttp.Json> last = new AtomicReference<>();
        VersionLookup lookup = readVersionPages(moduleRef(identifyString), level, versions, false,
                () -> false, last::set);
        if (lookup.getOutcome() == VersionLookup.Outcome.FOUND) {
            return ModuleListings.Answer.of(versions.stream().map(Version::version).toList());
        }
        ModuleListings.Answer<List<String>> problem = problem(last.get());
        return problem != null ? problem : ModuleListings.Answer.failed(ModuleListings.Problem.UNREADABLE);
    }

    private static <T> ModuleListings.Answer<T> problem(CatalogueHttp.Json answer) {
        if (answer.kind() == CatalogueHttp.Kind.OVERSIZE) {
            return ModuleListings.Answer.failed(ModuleListings.Problem.UNREADABLE);
        }
        if (answer.kind() != CatalogueHttp.Kind.OK && answer.kind() != CatalogueHttp.Kind.REDIRECT) {
            return ModuleListings.Answer.failed(ModuleListings.Problem.UNREACHABLE);
        }
        if (isMissing(answer)) {
            return ModuleListings.Answer.failed(ModuleListings.Problem.MISSING);
        }
        return answer.status() >= 200 && answer.status() <= 299 ? null
                : new ModuleListings.Answer<>(null, ModuleListings.Problem.REFUSED, answer.status());
    }

    /** @return the entry, or {@code null} without the identifier and name every entry must have */
    private static ModuleListings.Module listed(JsonObject card) {
        String identifier = string(card, "identifier");
        String name = string(card, "name");
        if (identifier == null || name == null) {
            return null;
        }
        String summary = string(card, "shortDescription");
        BigDecimal downloads = integer(card.get("downloads"));
        JsonElement category = card.get("category");
        BigDecimal number = category != null && category.isJsonObject()
                ? integer(category.getAsJsonObject().get("id")) : null;
        return new ModuleListings.Module(identifier, name, summary == null ? "" : summary,
                string(card, "latestVersion"), clamp(downloads, Long.MAX_VALUE),
                (int) clamp(number, Integer.MAX_VALUE));
    }

    /** @return the number between 0 and {@code most}, or 0 when it is absent */
    private static long clamp(BigDecimal number, long most) {
        return number == null ? 0 : number.max(BigDecimal.ZERO).min(BigDecimal.valueOf(most)).longValue();
    }

    /**
     * Reads the versions one framework can install, newest first as the catalogue lists them.
     * Reads every page before returning the list.
     *
     * @param identifyString the module's identify-string
     * @param level          this framework's API level
     * @return the versions, empty when the module is unknown, or {@code null} when the answer is unusable
     */
    static List<Version> versions(String identifyString, int level) {
        String ref = moduleRef(identifyString);
        if (ref == null) {
            return null;
        }
        List<Version> versions = new ArrayList<>();
        return lookUpVersions(ref, level, versions).isFailed() ? null : versions;
    }

    /**
     * Reads a version list without folding an unknown module into a successful empty list.
     * Reads every page, newest first as the catalogue lists them; a failure never exposes a partial list.
     *
     * @param identifyString the module's identify-string
     * @param level this framework's API level
     * @param versions collects the versions on success, including a successful empty list
     * @return {@code FOUND} with the module identifier on success, {@code NONE} only for an unknown
     *         module, or {@code FAILED} when the answer is unusable
     */
    static VersionLookup lookUpVersions(String identifyString, int level, List<Version> versions) {
        String ref = moduleRef(identifyString);
        if (ref == null) {
            return VersionLookup.failed("invalid module identifier");
        }
        return readVersionPages(ref, level, versions, false, () -> false, answer -> { });
    }

    /**
     * Reads one version.
     *
     * @param identifyString the module's identify-string
     * @param version        the version string
     * @return the version, or {@code null} when the catalogue does not offer it
     */
    static Version version(String identifyString, String version) {
        return lookupVersion(identifyString, version).value();
    }

    static Detail<Version> lookupVersion(String identifyString, String version) {
        String ref = moduleRef(identifyString);
        if (ref == null || version == null || version.trim().isEmpty()) {
            return new Detail<>(null, false);
        }
        String path = MODULES + "/" + ref + "/versions/" + encodeSegment(version.trim());
        CatalogueHttp.Json answer = CatalogueHttp.getJson(path);
        JsonObject object = dataObject(answer);
        return new Detail<>(object == null ? null : toVersion(object), isMissing(answer));
    }

    private static boolean isMissing(CatalogueHttp.Json answer) {
        return answer.kind() == CatalogueHttp.Kind.OK && answer.status() == 404;
    }

    /** A successful empty list alone means there is no compatible version. */
    static Version newestForChange(String identifyString, int level) {
        List<Version> versions = new ArrayList<>();
        VersionLookup lookup = lookUpVersions(identifyString, level, versions);
        if (lookup.getOutcome() != VersionLookup.Outcome.FOUND) {
            throw new LookupFailure(lookup.getOutcome() == VersionLookup.Outcome.NONE, null);
        }
        return newest(versions);
    }

    /**
     * Whether the catalogue knows a module at all.
     *
     * @param identifyString the module's identify-string
     * @return {@code FOUND} with its identifier, {@code NONE} when the catalogue does not know it,
     *         {@code FAILED} when the lookup established nothing
     */
    static VersionLookup moduleKnown(String identifyString) {
        String ref = moduleRef(identifyString);
        if (ref == null) {
            return VersionLookup.none();
        }
        CatalogueHttp.Json answer = CatalogueHttp.getJson(MODULES + "/" + ref);
        if (answer.kind() == CatalogueHttp.Kind.OVERSIZE) {
            return VersionLookup.failed(VersionLookup.TOO_LARGE);
        }
        if (answer.kind() != CatalogueHttp.Kind.OK) {
            return VersionLookup.failed("not reached");
        }
        if (answer.status() == 404) {
            return VersionLookup.none();
        }
        if (answer.status() < 200 || answer.status() > 299) {
            return VersionLookup.failed(VersionLookup.describe(answer.status(), answer.body()));
        }
        JsonObject card = dataObject(answer);
        if (card == null) {
            return VersionLookup.failed(VersionLookup.UNREADABLE);
        }
        String identifier = string(card, "identifier");
        return VersionLookup.found(identifier == null ? ref : identifier);
    }

    /**
     * Looks up a module's newest installable version, for a module the catalogue knows.
     *
     * @param identifyString the module's identify-string
     * @param level          this framework's API level
     * @return {@code FOUND} with the version, {@code NONE} when nothing installable (or nothing at
     *         all) is offered, {@code FAILED} when the lookup established nothing
     */
    static VersionLookup latestVersion(String identifyString, int level) {
        return latestVersion(identifyString, level, () -> false);
    }

    /** Looks up the latest version, checking cancellation before every version-page request. */
    static VersionLookup latestVersion(String identifyString, int level, BooleanSupplier stopped) {
        String ref = moduleRef(identifyString);
        if (ref == null) {
            return VersionLookup.none();
        }
        List<Version> versions = new ArrayList<>();
        VersionLookup lookup = readVersionPages(ref, level, versions, true, stopped, answer -> { });
        if (lookup.getOutcome() != VersionLookup.Outcome.FOUND) {
            return lookup;
        }
        Version newest = newest(versions);
        return newest == null ? VersionLookup.none() : VersionLookup.found(newest.version());
    }

    /**
     * Looks up the newest UltiTools version.
     *
     * @return {@code FOUND} with the version, or {@code FAILED} when the lookup established nothing
     */
    static VersionLookup frameworkNewest() {
        CatalogueHttp.Json answer = CatalogueHttp.getJson(FRAMEWORK);
        if (answer.kind() == CatalogueHttp.Kind.OVERSIZE) {
            return VersionLookup.failed(VersionLookup.TOO_LARGE);
        }
        if (answer.kind() != CatalogueHttp.Kind.OK) {
            return VersionLookup.failed("not reached");
        }
        if (answer.status() < 200 || answer.status() > 299) {
            return VersionLookup.failed(VersionLookup.describe(answer.status(), answer.body()));
        }
        JsonObject data = dataObject(answer);
        if (data == null) {
            return VersionLookup.failed(VersionLookup.UNREADABLE);
        }
        String version = string(data, "version");
        if (version == null) {
            return VersionLookup.failed(VersionLookup.UNREADABLE);
        }
        String text = version.trim();
        return text.isEmpty() ? VersionLookup.failed(VersionLookup.UNREADABLE) : VersionLookup.found(text);
    }

    /**
     * Checks a {@code download.url} against the configured base URL. The contract makes every URL
     * absolute ({@code https:} in production) and tells callers to use it as an opaque address, so
     * the URL is used as written, and only when it lies under the base URL: another host, another
     * scheme, a {@code user@host} form or a relative path is refused.
     *
     * @param url the value the catalogue answered
     * @return the URL, or {@code null} when it is relative or would leave the catalogue's origin
     */
    static String absoluteDownloadUrl(String url) {
        if (url == null || url.trim().isEmpty()) {
            return null;
        }
        String base = CatalogueHttp.baseUrl();
        if (base == null) {
            return null;
        }
        String value = url.trim();
        return value.length() <= MAX_URL_LENGTH && value.startsWith(base + "/") ? value : null;
    }

    /** @return the filter every versions request carries: this framework's level and the floor */
    static String levelQuery(int level) {
        return "?apiLevel=" + level + "&minApiLevel=" + ModuleApiLevels.MIN_INSTALLABLE_API_LEVEL;
    }

    /**
     * @param versions the versions to choose from, in any order
     * @return the one the catalogue marks as newest, the greatest otherwise, or {@code null}
     */
    static Version newest(List<Version> versions) {
        Version newest = null;
        for (Version version : versions) {
            if (version.latest()) {
                return version;
            }
            if (newest == null || VersionComparatorUtil.compare(version.version(), newest.version()) > 0) {
                newest = version;
            }
        }
        return newest;
    }

    /**
     * Collects pages privately until successful termination, so no caller observes a partial lookup.
     * Only the first total controls termination, but every page must carry a non-negative integer total.
     * Latest-only lookups may stop at the first marked version, just as {@link #newest} does.
     */
    private static VersionLookup readVersionPages(String ref, int level, List<Version> versions,
                                                 boolean stopAtLatest, BooleanSupplier stopped,
                                                 Consumer<CatalogueHttp.Json> received) {
        List<Version> collected = new ArrayList<>();
        Set<String> seenVersions = new HashSet<>();
        BigDecimal firstTotal = null;
        for (int page = 1; ; page++) {
            if (stopped.getAsBoolean()) {
                return VersionLookup.failed("stopped");
            }
            CatalogueHttp.Json answer = CatalogueHttp.getJson(MODULES + "/" + ref + "/versions" + levelQuery(level)
                    + "&page=" + page + "&pageSize=" + VERSION_PAGE_SIZE);
            received.accept(answer);
            VersionLookup failure = versionPageFailure(answer, page);
            if (failure != null) {
                return failure;
            }
            JsonObject data = dataObject(answer);
            BigDecimal total = versionPageTotal(data, page);
            if (total == null) {
                return VersionLookup.failed(VersionLookup.UNREADABLE);
            }
            List<Version> parsed = versionPageItems(data);
            if (parsed == null) {
                return VersionLookup.failed(VersionLookup.UNREADABLE);
            }
            if (page == 1) {
                firstTotal = total;
            }
            if (!appendVersionPage(collected, seenVersions, parsed, firstTotal, total)) {
                return VersionLookup.failed(VersionLookup.UNREADABLE);
            }
            if (finishedVersionPages(stopAtLatest, parsed, page, collected.size(), firstTotal)) {
                versions.addAll(collected);
                return VersionLookup.found(ref);
            }
        }
    }

    /** Refuses transport errors before interpreting any pagination fields. */
    private static VersionLookup versionPageFailure(CatalogueHttp.Json answer, int page) {
        if (answer.kind() == CatalogueHttp.Kind.OVERSIZE) {
            return VersionLookup.failed(VersionLookup.TOO_LARGE);
        }
        if (answer.kind() != CatalogueHttp.Kind.OK) {
            return VersionLookup.failed("not reached");
        }
        if (page == 1 && answer.status() == 404) {
            return VersionLookup.none();
        }
        if (answer.status() < 200 || answer.status() > 299) {
            return VersionLookup.failed(VersionLookup.describe(answer.status(), answer.body()));
        }
        return null;
    }

    /** Returns the non-negative total only when the response echoes the requested page and size. */
    private static BigDecimal versionPageTotal(JsonObject data, int page) {
        if (data == null) {
            return null;
        }
        BigDecimal total = integer(data.get("total"));
        BigDecimal responsePage = integer(data.get("page"));
        BigDecimal responseSize = integer(data.get("pageSize"));
        if (total == null || total.signum() < 0 || responsePage == null || responseSize == null
                || responsePage.compareTo(BigDecimal.valueOf(page)) != 0
                || responseSize.compareTo(BigDecimal.valueOf(VERSION_PAGE_SIZE)) != 0) {
            return null;
        }
        return total;
    }

    private static List<Version> versionPageItems(JsonObject data) {
        List<Version> parsed = parseVersions(data);
        return parsed == null || parsed.size() > VERSION_PAGE_SIZE ? null : parsed;
    }

    /** Validates page length and uniqueness before exposing its versions to the private collector. */
    private static boolean appendVersionPage(List<Version> collected, Set<String> seenVersions,
                                             List<Version> parsed, BigDecimal firstTotal, BigDecimal total) {
        BigDecimal readItems = BigDecimal.valueOf((long) collected.size() + parsed.size());
        if (parsed.size() < VERSION_PAGE_SIZE
                && (readItems.compareTo(firstTotal) < 0 || readItems.compareTo(total) < 0)) {
            return false;
        }
        for (Version version : parsed) {
            if (!seenVersions.add(version.version())) {
                return false;
            }
        }
        collected.addAll(parsed);
        return true;
    }

    private static boolean finishedVersionPages(boolean stopAtLatest, List<Version> parsed, int page,
                                                int readItems, BigDecimal firstTotal) {
        return (stopAtLatest && parsed.stream().anyMatch(Version::latest))
                || lastVersionPage(page, parsed.size(), readItems, firstTotal);
    }

    /** The bounded page-number protocol has no cursor and needs no extra request after a full last page. */
    private static boolean lastVersionPage(int page, int pageItems, int readItems, BigDecimal total) {
        return page >= MAX_VERSION_PAGE || pageItems < VERSION_PAGE_SIZE
                || BigDecimal.valueOf(readItems).compareTo(total) >= 0;
    }

    // ------------------------------------------------------------------ parsing

    /**
     * @return the versions an answer carries, or {@code null} when it carries no usable list: one
     *         version that breaks the contract makes the whole answer unusable, so the newest version
     *         is never chosen from a list the catalogue got wrong
     */
    private static List<Version> parseVersions(JsonObject data) {
        JsonElement value = data.get("items");
        if (value == null || !value.isJsonArray()) {
            return null;
        }
        JsonArray items = value.getAsJsonArray();
        List<Version> versions = new ArrayList<>();
        for (JsonElement item : items) {
            Version version = item.isJsonObject() ? toVersion(item.getAsJsonObject()) : null;
            if (version == null) {
                return null;
            }
            versions.add(version);
        }
        return versions;
    }

    private static JsonObject dataObject(CatalogueHttp.Json answer) {
        if (answer.kind() != CatalogueHttp.Kind.OK || answer.status() < 200 || answer.status() > 299) {
            return null;
        }
        return data(answer.body());
    }

    private static JsonArray itemsOf(CatalogueHttp.Json answer) {
        JsonObject data = dataObject(answer);
        if (data == null) {
            return null;
        }
        JsonElement items = data.get("items");
        return items != null && items.isJsonArray() ? items.getAsJsonArray() : null;
    }

    private static JsonObject data(String body) {
        if (body == null) {
            return null;
        }
        try {
            JsonObject root = JsonParser.parseString(body).getAsJsonObject();
            JsonElement data = root.get("data");
            return data != null && data.isJsonObject() ? data.getAsJsonObject() : null;
        } catch (RuntimeException unreadable) {
            return null;
        }
    }

    /**
     * Reads one version object, or refuses it: {@code null} when a field the install relies on breaks
     * the contract (see the class comment). A value of the wrong JSON type is a refusal, never an
     * exception.
     */
    private static Version toVersion(JsonObject object) {
        String version = string(object, "version");
        JsonElement latest = object.get("isLatest");
        String sha256 = string(object, "sha256");
        BigDecimal sizeBytes = integer(object.get("sizeBytes"));
        if (!hasVersionMetadata(version, latest, sha256, sizeBytes, object)) {
            return null;
        }
        JsonElement apiLevelValue = object.get("apiLevel");
        Integer apiLevel = null;
        if (!apiLevelValue.isJsonNull()) {
            BigDecimal level = integer(apiLevelValue);
            if (!validApiLevel(level)) {
                return null;
            }
            apiLevel = level.intValue();
        }
        JsonElement downloadValue = object.get("download");
        if (downloadValue == null || !downloadValue.isJsonObject()) {
            return null;
        }
        JsonObject download = downloadValue.getAsJsonObject();
        String kind = string(download, "kind");
        String url = string(download, "url");
        if (kind == null || ("public".equals(kind) && url == null)) {
            return null;
        }
        return new Version(version, latest.getAsBoolean(), sha256, sizeBytes.longValue(), apiLevel, kind,
                "public".equals(kind) ? url : null);
    }

    private static boolean validApiLevel(BigDecimal level) {
        return level != null && level.compareTo(BigDecimal.valueOf(MIN_API_LEVEL)) >= 0
                && level.compareTo(BigDecimal.valueOf(MAX_API_LEVEL)) <= 0;
    }

    private static boolean hasVersionMetadata(String version, JsonElement latest, String sha256,
                                               BigDecimal sizeBytes, JsonObject object) {
        return version != null && !version.trim().isEmpty() && latest != null && latest.isJsonPrimitive()
                && latest.getAsJsonPrimitive().isBoolean() && sha256 != null && SHA256.matcher(sha256).matches()
                && sizeBytes != null && sizeBytes.signum() > 0
                && sizeBytes.compareTo(BigDecimal.valueOf(MAX_SIZE_BYTES)) <= 0 && object.has("apiLevel");
    }

    /** @return the JSON number as an integer, or {@code null} when it is absent, not a number or not whole */
    private static BigDecimal integer(JsonElement value) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
            return null;
        }
        try {
            BigDecimal number = value.getAsBigDecimal();
            return number.signum() == 0 || number.stripTrailingZeros().scale() <= 0 ? number : null;
        } catch (NumberFormatException notANumber) {
            return null;
        }
    }

    /**
     * Maps a module card into the entity the public catalogue methods have always returned. A v2
     * module is identified by a ULID and an identifier, and the entity's numeric {@code id} has no
     * v2 counterpart, so it stays {@code 0}; {@code identifyString} is the field callers use.
     */
    private static PluginEntity toEntity(JsonObject card) {
        PluginEntity entity = new PluginEntity();
        entity.setIdentifyString(string(card, "identifier"));
        entity.setName(string(card, "name"));
        entity.setDescription(string(card, "description"));
        entity.setShortDescription(string(card, "shortDescription"));
        entity.setIcon(httpsUrl(string(card, "iconUrl")));
        entity.setDate(instant(string(card, "publishedAt")));
        entity.setModifiedTime(instant(string(card, "updatedAt")));
        return entity;
    }

    /** @return the URL when it is an absolute {@code https:} URL the contract allows, otherwise {@code null} */
    private static String httpsUrl(String url) {
        return url != null && url.length() <= MAX_URL_LENGTH && HTTPS_URL.matcher(url).matches() ? url : null;
    }

    private static String string(JsonObject object, String name) {
        JsonElement value = object.get(name);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()
                ? value.getAsString() : null;
    }

    private static Date instant(String text) {
        if (text == null || text.trim().isEmpty()) {
            return null;
        }
        try {
            return Date.from(Instant.parse(text.trim()));
        } catch (DateTimeParseException notAnInstant) {
            return null;
        }
    }

    private static String encodeSegment(String value) {
        try {
            return java.net.URLEncoder.encode(value, "UTF-8").replace("+", "%20");
        } catch (java.io.UnsupportedEncodingException impossible) {
            throw new IllegalStateException("UTF-8 is required by the Java runtime", impossible);
        }
    }
}
