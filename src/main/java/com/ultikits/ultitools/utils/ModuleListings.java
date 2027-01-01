package com.ultikits.ultitools.utils;

import java.util.List;
import java.util.Locale;

import com.ultikits.ultitools.manager.ModuleApiLevels;
import org.jetbrains.annotations.ApiStatus;

/**
 * What the administration pages read from the module catalogue. Every method blocks on the network, without a limit on
 * the total time, and must not be called on a server thread.
 */
@ApiStatus.Internal
public final class ModuleListings {
    /** The longest search text the catalogue accepts. */
    public static final int MAX_SEARCH = 100;

    private ModuleListings() {
    }

    /** The orders the catalogue offers. */
    public enum Sort {
        POPULAR, NEWEST, UPDATED, NAME;

        /** @return the value of the request parameter, also used in message keys */
        public String id() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** Why there is nothing to show. {@code BUSY} is for a page that did not ask the catalogue. */
    public enum Problem { UNREACHABLE, REFUSED, UNREADABLE, MISSING, BUSY }

    /** One catalogue entry; the category is its number, or 0 without one. */
    public record Module(String identifier, String name, String summary, String latestVersion, long downloads,
                         int category) {
    }

    /** One page of a search and the number of modules on all pages. */
    public record Page(List<Module> modules, int total) {
        public Page {
            modules = List.copyOf(modules);
        }
    }

    /** One module with its description and the versions this framework can install, newest first. */
    public record Details(Module module, String description, List<String> versions) {
        public Details {
            versions = List.copyOf(versions);
        }
    }

    /** A value, or the problem and the HTTP status of a refusal. */
    public record Answer<T>(T value, Problem problem, int status) {
        static <T> Answer<T> of(T value) {
            return new Answer<>(value, null, 0);
        }

        /** @return an answer without a value */
        public static <T> Answer<T> failed(Problem problem) {
            return new Answer<>(null, problem, 0);
        }
    }

    /**
     * Reads one page of a search.
     *
     * @param text     the search text, or blank for every module
     * @param sort     the order
     * @param page     the page number, from 1
     * @param pageSize the number of modules on a page
     * @return the page, which is empty past the end, or the problem
     */
    public static Answer<Page> search(String text, Sort sort, int page, int pageSize) {
        return CatalogueClient.search(text, sort, page, pageSize);
    }

    /**
     * Reads one module and its installable versions.
     *
     * @param identifier the module's catalogue identifier
     * @return the module, or the problem if either could not be read
     */
    public static Answer<Details> details(String identifier) {
        var card = CatalogueClient.card(identifier);
        if (card.problem() != null) {
            return card;
        }
        var versions = CatalogueClient.versionNames(identifier, ModuleApiLevels.frameworkLevel());
        return versions.problem() != null ? new Answer<>(null, versions.problem(), versions.status())
                : Answer.of(new Details(card.value().module(), card.value().description(), versions.value()));
    }
}
