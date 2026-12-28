package com.ultikits.ultitools.abstracts;

import java.io.IOException;
import java.lang.reflect.Field;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.logging.Logger;

import org.jetbrains.annotations.ApiStatus;

import com.ultikits.ultitools.config.ConfigOwner;
import com.ultikits.ultitools.config.document.ConfigDocument;
import com.ultikits.ultitools.config.document.ConfigLoadResult;
import com.ultikits.ultitools.config.document.OperatorFileWriter;
import com.ultikits.ultitools.config.document.OwnedPaths;
import com.ultikits.ultitools.annotations.ConfigEntry;
import com.ultikits.ultitools.exceptions.ErrorCode;


final class ConfigEntityComments {
    private final AbstractConfigEntity entity;
    private final AbstractConfigEntity.StartupConfigWriter startupWriter;
    private final BiPredicate<ConfigOwner, String> configThreadAllowed;
    private final Logger logger;

    ConfigEntityComments(AbstractConfigEntity entity, AbstractConfigEntity.StartupConfigWriter startupWriter,
            BiPredicate<ConfigOwner, String> configThreadAllowed, Logger logger) {
        this.entity = entity;
        this.startupWriter = startupWriter;
        this.configThreadAllowed = configThreadAllowed;
        this.logger = logger;
    }

    private boolean isTokenComment(Field field) {
        return field.getAnnotation(ConfigEntry.class).comment().trim().matches("\\{[^{}]+\\}");
    }

    private String resolvedComment(Field field) {
        String literal = field.getAnnotation(ConfigEntry.class).comment();
        if (!isTokenComment(field)) { return literal; }
        String token = literal.trim();
        String key = token.substring(1, token.length() - 1);
        String resolved = null;
        try {
            resolved = entity.configOwner.texts().flatMap(texts -> texts.resolve(key)).orElse(null);
        } catch (RuntimeException unavailable) {
            // Catalogue failure must not prevent configuration values from loading.
        }
        if (resolved != null) { return resolved; }
        if (entity.warnedCommentKeys.add(entity.configSettings().fieldPath(field))) {
            logger.warning(ConfigEntityValidation.configDiagnostic(ErrorCode.CONFIG_COMMENT_KEY_MISSING,
                    entity.configOwner.diagnosticLabel() + ", file '" + entity.configFilePath
                            + "', key '" + entity.configSettings().fieldPath(field) + "': missing comment catalogue key '" + key + "'"));
        }
        return token;
    }

    /**
     * Writes the framework's comment above {@code field}'s key in {@code target}: for a token comment, only the
     * runs of comment lines {@link #frameworkCommentRanges} identifies as the framework's are replaced, and a comment
     * that is the operator's is left as it is; a literal comment is written only for a key just inserted, which
     * has no comment yet.
     *
     * @return whether a comment line changed
     */
    boolean addEntryComment(ConfigDocument target, Field field) {
        String comment = resolvedComment(field);
        if (comment.isEmpty()) { return false; }
        List<String> at = entity.configSettings().keysIn(target, field);
        List<String> before = target.blockComment(at);
        Map<Integer, Integer> ranges = isTokenComment(field) ? frameworkCommentRanges(target, field)
                : Map.of(before.size(), before.size());
        if (ranges.isEmpty()) { return false; }
        // Merge-inherited entries exist in the plain view but need their own explicit comment owner.
        target.set(at, target.get(at));
        target.replaceFrameworkCommentRanges(at, ranges, Collections.singletonList(comment));
        return !before.equals(target.blockComment(at));
    }

    /**
     * Finds every non-overlapping exact framework rendering in the key's comment block (#604, #1210).
     * At each position the longest match wins; blank and operator lines are never part of a match.
     * An otherwise empty block allows insertion immediately above the key.
     */
    private Map<Integer, Integer> frameworkCommentRanges(ConfigDocument target, Field field) {
        List<String> comment = target.blockCommentAsWritten(entity.configSettings().keysIn(target, field));
        if (comment.stream().allMatch(java.util.Objects::isNull)) {
            return Map.of(comment.size(), comment.size());
        }
        Map<Integer, Integer> matches = new LinkedHashMap<>();
        List<List<String>> renderings = frameworkRenderings(field);
        for (int start = 0; start < comment.size();) {
            int end = start;
            for (List<String> known : renderings) {
                int after = start + known.size();
                if (after > end && after <= comment.size() && comment.subList(start, after).equals(known)) {
                    end = after;
                }
            }
            if (end > start) { matches.put(start, end); }
            start = Math.max(start + 1, end);
        }
        return matches;
    }

    /**
     * The module's bundled plain texts, explicitly registered previous comments, the current effective rendering,
     * and the bare token, each in the byte form {@link ConfigDocument#setFrameworkComment} writes.
     * Overrides count only when they supply the current rendering for this key. The framework never writes empty
     * comments, so it cannot claim an operator's bare {@code #}.
     */
    private List<List<String>> frameworkRenderings(Field field) {
        String token = field.getAnnotation(ConfigEntry.class).comment().trim();
        String key = token.substring(1, token.length() - 1);
        Set<List<String>> known = new LinkedHashSet<>();
        List<String> texts = new ArrayList<>();
        try {
            entity.configOwner.texts().ifPresent(moduleTexts -> texts.addAll(moduleTexts.shippedTemplates(key)));
        } catch (RuntimeException unavailable) {
            // Unavailable bundled messages do not make an unrecognised comment ours.
        }
        texts.addAll(Arrays.asList(field.getAnnotation(ConfigEntry.class).previousComments()));
        texts.add(resolvedComment(field));
        texts.add(token);
        for (String text : texts) {
            if (text != null && !text.isEmpty()) { known.add(renderedComment(text)); }
        }
        return new ArrayList<>(known);
    }

    /** The comment lines {@code text} becomes when the framework writes it, in their written byte form. */
    private static List<String> renderedComment(String text) {
        ConfigDocument presentation = ConfigDocument.empty();
        List<String> key = Collections.singletonList("key");
        presentation.set(key, null);
        presentation.setFrameworkComment(key, Collections.singletonList(text));
        return presentation.blockCommentAsWritten(key);
    }

    boolean updateTokenComments(ConfigDocument target) {
        boolean changed = false;
        for (Field field : entity.configSettings().configEntryFields()) {
            if (isTokenComment(field) && target.contains(entity.configSettings().keysIn(target, field))) {
                changed |= addEntryComment(target, field);
            }
        }
        return changed;
    }

    String panelComment(Field field) {
        // Reuse the storage boundary's sole sanitation policy, including every YAML line break.
        ConfigDocument presentation = ConfigDocument.empty();
        presentation.set(entity.configSettings().keys(field), null);
        presentation.setFrameworkComment(entity.configSettings().keys(field), Collections.singletonList(resolvedComment(field)));
        return String.join("\n", presentation.blockComment(entity.configSettings().keys(field)));
    }

    /**
     * Whether a framework token comment in {@code target} differs from what the current language renders,
     * without changing {@code target}: the framework's own runs ({@link #frameworkCommentRanges}) compared, in their
     * written byte form, with the current rendering; a comment that is the operator's never differs.
     *
     * @param target the document as read
     * @return whether a comment-only write would change a comment
     */
    boolean tokenCommentsDiffer(ConfigDocument target) {
        for (Field field : entity.configSettings().configEntryFields()) {
            if (!isTokenComment(field) || !target.contains(entity.configSettings().keysIn(target, field))) { continue; }
            String resolved = resolvedComment(field);
            if (resolved.isEmpty()) { continue; }
            List<String> current = target.blockCommentAsWritten(entity.configSettings().keysIn(target, field));
            List<String> desired = renderedComment(resolved);
            for (var range : frameworkCommentRanges(target, field).entrySet()) {
                if (!current.subList(range.getKey(), range.getValue()).equals(desired)) { return true; }
            }
        }
        return false;
    }

    /**
     * The config write gate owns only the ranges {@link #frameworkCommentRanges} identified in the file as read.
     *
     * @param owned the ownership being built
     * @param read  the document as read, holding the bytes the write is checked against
     */
    void ownFrameworkComments(OwnedPaths.Builder owned, ConfigDocument read) {
        for (Field field : entity.configSettings().configEntryFields()) {
            if (!isTokenComment(field) || !read.contains(entity.configSettings().keysIn(read, field))) { continue; }
            String resolved = resolvedComment(field);
            if (resolved.isEmpty()) { continue; }
            var ranges = frameworkCommentRanges(read, field);
            if (ranges.entrySet().stream().anyMatch(range -> range.getKey().equals(range.getValue()))) {
                owned.frameworkComment(entity.configSettings().keysIn(read, field), 0);
            } else if (!ranges.isEmpty()) {
                owned.frameworkCommentRanges(entity.configSettings().keysIn(read, field), ranges, renderedComment(resolved).size());
            }
        }
    }

    /**
     * Rewrites the framework's token comments in the current language through the config write gate
     * ({@link OperatorFileWriter}), at start-up and on reload. This cannot overwrite operator content: the write
     * owns only the comment lines the framework identified as its own above token-commented keys (#604; an
     * operator's comment, or the lines above the framework's run, are not owned), the gate verifies that every
     * other byte of the file is unchanged after rendering and writes nothing when the file no longer holds the
     * bytes {@code loaded} read, and it refuses a file using anchors. A refusal or an I/O failure logs one warning
     * and changes no save state, so no later save follows from it (#603); nothing is written at stop.
     *
     * @param loaded the load being bound (LOADED)
     * @return the gate's result, or {@code null} after an I/O failure
     */
    OperatorFileWriter.Result rewriteTokenComments(ConfigLoadResult loaded, boolean initialize) {
        OwnedPaths.Builder owned = OwnedPaths.builder();
        ownFrameworkComments(owned, loaded.document());
        var path = entity.configOwner.configFile(entity.configFilePath).toPath();
        Exception cause;
        try {
            if (initialize) {
                return startupWriter.write(entity.configOwner, path, owned.build(), ConfigEntityLoading.expectedBase(loaded),
                        this::updateTokenComments,
                        () -> failure -> entity.configLoading().initializationNotPublished(loaded.document(), entity.savedSnapshot, ConfigEntityLoading.expectedBase(loaded), failure));
            }
            return OperatorFileWriter.write(path, owned.build(), ConfigEntityLoading.expectedBase(loaded), this::updateTokenComments);
        } catch (IOException failure) {
            entity.configWrites().noteFailedWrite(failure);
            cause = failure;
        } catch (RuntimeException failure) {
            cause = failure;
        }
        logger.warning(entity.configValidation().ownerLabel() + ": Cannot rewrite comments in " + entity.configFilePath + ": "
                + cause.getClass().getSimpleName() + "; the file keeps its comments");
        return null;
    }

    @ApiStatus.Internal
    void refreshFrameworkComments() {
        if (!configThreadAllowed.test(entity.configOwner,
                "refresh comments " + entity.configFilePath)) { return; }
        synchronized (entity) {
            if (entity.document == null || entity.configOwner == null || entity.lastLoadUnparseable || entity.pendingInitialization != null
                    || entity.commentWriteNotAppliedAtLoad || entity.fileNotRestored) {
                return;
            }
            // Reuse the bound document for the common no-op. A real language change must still account for
            // intervening edits, including edits to the comment lines themselves. Load maintenance already ran.
            if (!tokenCommentsDiffer(entity.document)) { return; }
            ConfigLoadResult fresh = ConfigDocument.loadForStartup(entity.configOwner.configFile(entity.configFilePath).toPath(), null);
            if (fresh.state() != ConfigLoadResult.State.LOADED || !tokenCommentsDiffer(fresh.document())) { return; }
            OperatorFileWriter.Result result = rewriteTokenComments(fresh, false);
            if (result != null && result.applied() && ConfigEntityLoading.entityFingerprint(fresh.fingerprint()).equals(entity.savedFileFingerprint)) {
                // The file held exactly the bytes this entity bound; it now holds them with the refreshed comments.
                entity.document = result.document();
                entity.savedFileFingerprint = ConfigEntityLoading.entityFingerprint(result.fingerprint());
            }
        }
    }

}
