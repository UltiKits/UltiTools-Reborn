package com.ultikits.ultitools.utils;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.NoSuchAlgorithmException;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;

import org.jetbrains.annotations.ApiStatus;

/**
 * The TLS settings of every encrypted connection the framework opens itself (as of 7.13.1).
 * <p>
 * They are Java's default certificate settings as fixed when this process first used them:
 * Java's trust store, or the stores that {@code javax.net.ssl.trustStore} and
 * {@code javax.net.ssl.keyStore} named at that moment. A system property changed before then applies
 * here as well. The replaceable process-wide defaults ({@link SSLContext#setDefault},
 * {@link HttpsURLConnection#setDefaultSSLSocketFactory} and
 * {@link HttpsURLConnection#setDefaultHostnameVerifier}) are never read.
 */
@ApiStatus.Internal
public final class FrameworkTls {

    private static SSLSocketFactory socketFactory;

    private FrameworkTls() {
    }

    /**
     * Always returns the same object: the JDK reuses an open HTTPS connection only for an equal factory.
     *
     * @return the socket factory for the framework's connections
     * @throws IOException if the JVM cannot load its TLS settings, for example an unreadable key store
     */
    public static synchronized SSLSocketFactory socketFactory() throws IOException {
        if (socketFactory == null) {
            socketFactory = context().getSocketFactory();
        }
        return socketFactory;
    }

    /**
     * The same settings for a {@link java.net.http.HttpClient}, which checks host names itself.
     *
     * @return the JDK's own default context
     * @throws IOException if the JVM cannot load its TLS settings, for example an unreadable key store
     */
    public static SSLContext context() throws IOException {
        try {
            // Not SSLContext.getDefault(): that returns whatever was last passed to setDefault.
            // "Default" is the standard name of the JDK's own default context, not an old protocol version.
            // nosemgrep: java.lang.security.audit.weak-ssl-context.weak-ssl-context
            return SSLContext.getInstance("Default");
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("The TLS settings of this JVM could not be loaded", e);
        }
    }

    /**
     * Opens {@code url} like {@link URL#openConnection()}; an HTTPS connection gets the framework's settings.
     *
     * @param url an {@code http} or {@code https} URL
     * @return the connection, not yet connected
     * @throws IOException if the connection cannot be created or the TLS settings cannot be loaded
     */
    static HttpURLConnection open(URL url) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        if (connection instanceof HttpsURLConnection https) {
            https.setSSLSocketFactory(socketFactory());
            // The JDK compares the certificate with the host name itself and asks this only when they differ.
            https.setHostnameVerifier((host, session) -> false);
        }
        return connection;
    }
}
