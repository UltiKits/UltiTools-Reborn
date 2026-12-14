package com.ultikits.ultitools.utils;

import static com.ultikits.ultitools.text.Arg.number;
import static com.ultikits.ultitools.text.Arg.string;
import static com.ultikits.ultitools.utils.PluginInstallUtils.PART_SUFFIX;

import java.io.File;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.function.BiFunction;
import java.util.logging.Level;
import java.util.logging.Logger;

import com.ultikits.ultitools.manager.ModuleApiLevels;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.utils.PluginInstallUtils.PendingResult;

final class ModuleDownload {
    private final Logger logger;
    private final BiFunction<MessageKey, Arg[], String> render;

    ModuleDownload(Logger logger, BiFunction<MessageKey, Arg[], String> render) {
        this.logger = logger;
        this.render = render;
    }

    /**
     * Verifies the download, then checks it as an archive and by its declared {@code api-version},
     * and either renames it to {@code fileName} or deletes it. No partial file survives this method,
     * whatever happens.
     */
    PendingResult downloadAndAdmit(String url, CatalogueClient.Version metadata, String fileName,
                                   File folder, String requested, String version, int level) {
        File part = new File(folder, fileName + PART_SUFFIX);
        VerifiedDownload.Result download = VerifiedDownload.fetch(url, metadata.sha256(), metadata.sizeBytes(),
                part.toPath());
        if (download.kind() != VerifiedDownload.Kind.OK) {
            logger.log(Level.SEVERE, failureLine(requested, version, download.kind()));
            logger.log(Level.FINE, "Catalogue download for " + requested + " " + version + " was refused: "
                    + download.kind() + "; expected sha256 " + VerifiedDownload.shortHash(metadata.sha256())
                    + ", size " + metadata.sizeBytes());
            return isIntegrityFailure(download.kind())
                    ? PendingResult.reply(UpmKeys.INSTALL_REFUSED_INTEGRITY_FAILED,
                            string("module", requested), string("version", version))
                    : PendingResult.reply(download.kind() == VerifiedDownload.Kind.NOT_AVAILABLE
                            ? UpmKeys.INSTALL_REFUSED_UNAVAILABLE : UpmKeys.INSTALL_REFUSED_DOWNLOAD_FAILED,
                            string("module", requested), string("version", version));
        }
        boolean admitted = false;
        try {
            PendingResult refusal = refusalOf(part, requested, version, level);
            if (refusal != null) {
                return refusal;
            }
            moveIntoPlace(part, new File(folder, fileName));
            admitted = true;
        } catch (IOException e) {
            logger.log(Level.SEVERE, "Failed to install " + requested + " " + version + ": " + e.getMessage());
            return PendingResult.reply(UpmKeys.INSTALL_REFUSED_SAVE_FAILED,
                    string("module", requested), string("version", version));
        } finally {
            if (!admitted) {
                deleteQuietly(part);
            }
        }
        return null;
    }

    /**
     * The one line an operator sees when a download did not pass its checks: the module, the
     * version and the reason, and that nothing was installed. A withdrawn version, a transport
     * failure and an integrity failure cannot be mistaken for one another; every integrity failure
     * (hash, size, hash header, no usable hash or size) is the catalogue text
     * {@link UtilsKeys#INSTALL_REASON_INTEGRITY_FAILED} in the server's language (plan 22-22), and
     * which check failed is on the FINE line beside it. Only short hash prefixes may join it in the
     * local log, never a whole URL.
     *
     * @param module the module as the operator asked for it
     * @param version the version
     * @param kind why the download was refused
     * @return the line
     */
    String failureLine(String module, String version, VerifiedDownload.Kind kind) {
        if (isIntegrityFailure(kind)) {
            return render.apply(UtilsKeys.INSTALL_REASON_INTEGRITY_FAILED,
                    new Arg[]{string("module", module), string("version", version)});
        }
        switch (kind) {
            case NOT_AVAILABLE:
                // 403/404: the contract uses 404 for every version that is not public.
                return module + " " + version
                        + " is not available for download (withdrawn, unpublished or not licensed);"
                        + " nothing was installed.";
            case IO_ERROR:
            default:
                // A timeout, a broken stream, a 5xx or a redirect: the bytes never arrived whole.
                return "Could not download " + module + " " + version
                        + " (the download did not complete); nothing was installed.";
        }
    }

    /**
     * @param kind why a download was refused
     * @return whether the bytes, the header or the catalogue entry failed the integrity check, as opposed to a
     *         version that is not offered or a download that did not complete
     */
    private static boolean isIntegrityFailure(VerifiedDownload.Kind kind) {
        return kind == VerifiedDownload.Kind.HASH_MISMATCH || kind == VerifiedDownload.Kind.SIZE_MISMATCH
                || kind == VerifiedDownload.Kind.HEADER_MISMATCH || kind == VerifiedDownload.Kind.MISSING_METADATA;
    }

    /** @return whether the catalogue offers the version only with a licence */
    /**
     * Why a downloaded JAR is not installed, or {@code null} to install it: the archive guard the
     * module loader applies ({@link SecurityPolicy#isSafeFileStructure}; the {@code .jar} suffix
     * check of {@link SecurityPolicy#isValidModuleJar} does not apply to the {@code .part} name), then
     * the declared {@code api-version}.
     */
    private PendingResult refusalOf(File part, String requested, String version, int level) {
        int floor = ModuleApiLevels.MIN_INSTALLABLE_API_LEVEL;
        if (!isSafeArchive(part)) {
            return PendingResult.reply(UpmKeys.INSTALL_REFUSED_JAR_INVALID, string("module", requested),
                    string("version", version));
        }
        String declared = PluginYmlReader.readFromStagedJar(part).getApiVersion();
        if (declared == null || declared.trim().isEmpty()) {
            return PendingResult.reply(UpmKeys.INSTALL_REFUSED_JAR_NO_LEVEL, string("module", requested),
                    string("version", version), number("level", level), number("floor", floor), number("max", level));
        }
        Integer moduleLevel = ModuleApiLevels.parse(declared);
        if (moduleLevel == null || !ModuleApiLevels.isInstallable(moduleLevel, floor, level)) {
            return PendingResult.reply(UpmKeys.INSTALL_REFUSED_JAR_LEVEL_REFUSED, string("module", requested),
                    string("version", version), string("declared", declared.trim()),
                    number("level", level), number("floor", floor), number("max", level));
        }
        return null;
    }

    private boolean isSafeArchive(File file) {
        try (java.util.jar.JarFile jar = new java.util.jar.JarFile(file)) {
            return SecurityPolicy.isSafeFileStructure(file.length(), jar.size());
        } catch (IOException | SecurityException e) {
            logger.log(Level.FINE, "Downloaded file is not a readable JAR: " + file.getName(), e);
            return false;
        }
    }

    /** Renames the checked download to its final name in one step, replacing a file of that name. */
    private static void moveIntoPlace(File part, File target) throws IOException {
        try {
            Files.move(part.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(part.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private void deleteQuietly(File file) {
        try {
            Files.deleteIfExists(file.toPath());
        } catch (IOException | SecurityException e) {
            logger.log(Level.WARNING, "Could not delete the unchecked download " + file.getAbsolutePath(), e);
        }
    }

    /**
     * The staging download: the same verification the install applies, because a staged update
     * becomes the module that loads at the next start. The link is the version's {@code
     * download.url}, used as written; the metadata it is checked against is the version object the
     * caller has just read through the contract's version route, so staging never trusts a hash it
     * did not just fetch.
     *
     * @param link     the absolute version download URL
     * @param metadata the version, as the catalogue's version route just answered it
     * @param fileName the file name to write
     * @param folder   the folder to write it into
     * @throws IOException when the catalogue offers no public download or the file does not verify
     */
    void downloadVerified(String link, CatalogueClient.Version metadata, String fileName, File folder)
            throws IOException {
        if (metadata == null) {
            throw new IOException("the version's catalogue entry could not be read");
        }
        if (!metadata.downloadable()) {
            throw new IOException("the catalogue offers no public download for this version");
        }
        File part = new File(folder, fileName + PART_SUFFIX);
        VerifiedDownload.Result result = VerifiedDownload.fetch(link, metadata.sha256(), metadata.sizeBytes(),
                part.toPath());
        if (result.kind() == VerifiedDownload.Kind.OK) {
            moveIntoPlace(part, new File(folder, fileName));
            return;
        }
        logger.log(Level.SEVERE, failureLine(fileName, metadata.version(), result.kind()));
        throw new IOException("the downloaded file did not pass its integrity check (" + reasonOf(result.kind()) + ")");
    }

    /** @return the reason a staged download was refused, as the update reason names it */
    static String reasonOf(VerifiedDownload.Kind kind) {
        switch (kind) {
            case SIZE_MISMATCH:
                return "size mismatch";
            case HEADER_MISMATCH:
                return "hash header mismatch";
            case MISSING_METADATA:
                return "no usable hash or size in the catalogue entry";
            case NOT_AVAILABLE:
                return "not available";
            case IO_ERROR:
                return "download did not complete";
            default:
                return "hash mismatch";
        }
    }

}
