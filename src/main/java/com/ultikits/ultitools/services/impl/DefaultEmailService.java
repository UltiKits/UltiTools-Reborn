package com.ultikits.ultitools.services.impl;

import org.bukkit.configuration.file.FileConfiguration;

import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.security.SecureRandom;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadFactory;
import java.util.function.BooleanSupplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;

import javax.mail.Authenticator;
import javax.mail.Message;
import javax.mail.MessagingException;
import javax.mail.PasswordAuthentication;
import javax.mail.Session;
import javax.mail.Transport;
import javax.mail.internet.InternetAddress;
import javax.mail.internet.MimeMessage;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.services.EmailService;
import com.ultikits.ultitools.utils.FrameworkTls;

/**
 * Default implementation of EmailService using JavaMail.
 *
 * @author wisdomme
 * @version 1.0.0
 * @since 6.2.0
 */
@Service
public class DefaultEmailService implements EmailService {

    private static final Logger LOGGER = Logger.getLogger(DefaultEmailService.class.getName());
    private static final String ALPHANUMERIC = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ";
    private static final String NUMERIC = "0123456789";
    private static final SecureRandom RANDOM = new SecureRandom();
    /**
     * The local part of an address anywhere in a text, also with a percent-encoded at sign.
     * Group 1 is the character that stays readable, group 2 the at sign.
     */
    private static final Pattern ADDRESS_LOCAL_PART =
            Pattern.compile("(?<![^\\s<>()\\[\\]\",;:@])([^\\s<>()\\[\\]\",;:@])[^\\s<>()\\[\\]\",;:@]*?(@|%40)");

    private static final String HOST_MISMATCH = "the server's certificate is not valid for the name in "
            + "email.smtp.host. Set email.smtp.host to a DNS name that the certificate covers, then run /ul reload.";

    /** One thread for each email of the asynchronous methods, which keeps them off the JVM's common pool. */
    private static final ThreadFactory MAIL_THREADS = Thread.ofVirtual().name("UltiTools-Mail-", 0)
            .inheritInheritableThreadLocals(false).factory();

    /** The asynchronous emails that can be sent at the same time; the others wait. */
    private final Semaphore mailSlots = new Semaphore(4, true);

    private volatile String lastError;

    /**
     * Creates a session with the settings in {@code config}. Every email and every connection test gets its own, so
     * each uses the settings of the last {@code /ul reload}. A session holds settings only, no connection or thread.
     */
    private static Session createSession(FileConfiguration config) throws MessagingException {
        Properties props = new Properties();
        String host = config.getString("email.smtp.host", "");
        int port = config.getInt("email.smtp.port", 587);
        boolean ssl = config.getBoolean("email.smtp.ssl", false);
        boolean starttls = config.getBoolean("email.smtp.starttls", true);
        int connectionTimeout = config.getInt("email.smtp.connectionTimeout", 10000);
        int readTimeout = config.getInt("email.smtp.readTimeout", 10000);
        boolean debug = config.getBoolean("email.debug", false);

        props.put("mail.smtp.host", host);
        props.put("mail.smtp.port", String.valueOf(port));
        props.put("mail.smtp.auth", "true");
        props.put("mail.smtp.ssl.checkserveridentity", "true");
        props.put("mail.smtp.connectiontimeout", String.valueOf(connectionTimeout));
        props.put("mail.smtp.timeout", String.valueOf(readTimeout));

        if (ssl) {
            props.put("mail.smtp.ssl.enable", "true");
        }

        if (starttls) {
            props.put("mail.smtp.starttls.enable", "true");
            props.put("mail.smtp.starttls.required", "true");
        }

        if (ssl || starttls) {
            try {
                props.put("mail.smtp.ssl.socketFactory", FrameworkTls.socketFactory());
            } catch (IOException e) {
                throw new MessagingException(e.getMessage(), e);
            }
            // Use only this factory; JavaMail would otherwise fall back to the process-wide default one.
            props.put("mail.smtp.socketFactory.fallback", "false");
        }

        final String username = config.getString("email.smtp.username", "");
        final String password = config.getString("email.smtp.password", "");

        Session session = Session.getInstance(props, new Authenticator() {
            @Override
            protected PasswordAuthentication getPasswordAuthentication() {
                return new PasswordAuthentication(username, password);
            }
        });

        session.setDebug(debug);
        return session;
    }

    private static FileConfiguration currentConfig() {
        UltiTools instance = UltiTools.getInstance();
        return instance == null ? null : instance.getConfig();
    }

    private static boolean isConfigured(FileConfiguration config) {
        if (config == null) {
            return false;
        }
        boolean enabled = config.getBoolean("email.enable", false);
        String host = config.getString("email.smtp.host", "");
        String username = config.getString("email.smtp.username", "");
        String password = config.getString("email.smtp.password", "");

        return enabled &&
                host != null && !host.isEmpty() && !host.equals("smtp.example.com") &&
                username != null && !username.isEmpty() &&
                password != null && !password.isEmpty();
    }

    @Override
    public boolean isEnabled() {
        return isConfigured(currentConfig());
    }

    @Override
    public boolean sendEmail(String to, String subject, String content) {
        return sendMailInternal(currentConfig(), to, subject, content, false);
    }

    @Override
    public boolean sendEmail(List<String> recipients, String subject, String content) {
        if (recipients == null || recipients.isEmpty()) {
            lastError = "Recipients list is empty";
            return false;
        }

        FileConfiguration config = currentConfig();
        boolean allSuccess = true;
        for (String recipient : recipients) {
            if (!sendMailInternal(config, recipient, subject, content, false)) {
                allSuccess = false;
            }
        }
        return allSuccess;
    }

    @Override
    public boolean sendHtmlEmail(String to, String subject, String htmlContent) {
        return sendMailInternal(currentConfig(), to, subject, htmlContent, true);
    }

    @Override
    public boolean sendHtmlEmail(List<String> recipients, String subject, String htmlContent) {
        if (recipients == null || recipients.isEmpty()) {
            lastError = "Recipients list is empty";
            return false;
        }

        FileConfiguration config = currentConfig();
        boolean allSuccess = true;
        for (String recipient : recipients) {
            if (!sendMailInternal(config, recipient, subject, htmlContent, true)) {
                allSuccess = false;
            }
        }
        return allSuccess;
    }

    @Override
    public CompletableFuture<Boolean> sendEmailAsync(String to, String subject, String content) {
        return sendAsync(() -> sendEmail(to, subject, content));
    }

    @Override
    public CompletableFuture<Boolean> sendHtmlEmailAsync(String to, String subject, String htmlContent) {
        return sendAsync(() -> sendHtmlEmail(to, subject, htmlContent));
    }

    @Override
    public String generateVerificationCode(int length) {
        if (length < 1) length = 6;
        if (length > 20) length = 20;

        StringBuilder code = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            code.append(NUMERIC.charAt(RANDOM.nextInt(NUMERIC.length())));
        }
        return code.toString();
    }

    @Override
    public String generateAlphanumericCode(int length) {
        if (length < 1) length = 6;
        if (length > 20) length = 20;

        StringBuilder code = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            code.append(ALPHANUMERIC.charAt(RANDOM.nextInt(ALPHANUMERIC.length())));
        }
        return code.toString();
    }

    @Override
    public boolean sendVerificationCodeEmail(String to, String verificationCode, String serverName, int expiryMinutes) {
        String subject = String.format("[%s] 邮箱验证码 / Email Verification Code", serverName);
        String htmlContent = buildVerificationEmailTemplate(verificationCode, serverName, expiryMinutes);
        return sendHtmlEmail(to, subject, htmlContent);
    }

    @Override
    public CompletableFuture<Boolean> sendVerificationCodeEmailAsync(String to, String verificationCode,
                                                                      String serverName, int expiryMinutes) {
        return sendAsync(() -> sendVerificationCodeEmail(to, verificationCode, serverName, expiryMinutes));
    }

    /** Gives the slot back before the result is published, so a callback can wait for another email. */
    private CompletableFuture<Boolean> sendAsync(BooleanSupplier send) {
        return CompletableFuture.supplyAsync(() -> {
            mailSlots.acquireUninterruptibly();
            try {
                return send.getAsBoolean();
            } finally {
                mailSlots.release();
            }
        }, task -> MAIL_THREADS.newThread(task).start());
    }

    @Override
    public boolean testConnection() {
        FileConfiguration config = currentConfig();
        if (!isConfigured(config)) {
            lastError = "Email service is not enabled";
            return false;
        }

        try {
            Transport transport = createSession(config).getTransport("smtp");
            String host = config.getString("email.smtp.host", "");
            int port = config.getInt("email.smtp.port", 587);
            String username = config.getString("email.smtp.username", "");
            String password = config.getString("email.smtp.password", "");

            transport.connect(host, port, username, password);
            transport.close();

            lastError = null;
            LOGGER.info("[UltiTools] Email SMTP connection test successful");
            return true;
        } catch (MessagingException e) {
            recordFailure("SMTP connection test failed: ", e);
            return false;
        }
    }

    @Override
    public String getLastError() {
        return lastError;
    }

    @Override
    public String getName() {
        return "EmailService";
    }

    @Override
    public String getAuthor() {
        return "UltiKits";
    }

    @Override
    public int getVersion() {
        return 1;
    }

    /**
     * Internal method to send email
     */
    private boolean sendMailInternal(FileConfiguration config, String to, String subject, String content, boolean isHtml) {
        if (!isConfigured(config)) {
            lastError = "Email service is not enabled. Please configure it in config.yml";
            LOGGER.warning("[UltiTools] " + lastError);
            return false;
        }

        if (to == null || to.isEmpty()) {
            lastError = "Recipient email address is empty";
            return false;
        }

        if (!isValidEmail(to)) {
            lastError = "Invalid recipient email address: " + maskAddresses(to);
            return false;
        }

        try {
            Transport.send(createMessage(config, to, subject, content, isHtml));
            lastError = null;

            LOGGER.info("[UltiTools] Email sent successfully to: " + maskAddresses(to));
            return true;
        } catch (Exception e) {
            recordFailure("Failed to send email: ", e);
            return false;
        }
    }

    private MimeMessage createMessage(FileConfiguration config, String to, String subject, String content,
                                      boolean isHtml) throws MessagingException, UnsupportedEncodingException {
        MimeMessage message = new MimeMessage(createSession(config));
        String fromAddress = config.getString("email.from.address", "");
        String fromName = config.getString("email.from.name", "");
        if (fromAddress == null || fromAddress.isEmpty()) {
            fromAddress = config.getString("email.smtp.username", "");
        }
        if (fromName == null || fromName.isEmpty()) {
            fromName = "UltiTools";
        }

        message.setFrom(new InternetAddress(fromAddress, fromName, "UTF-8"));
        message.setRecipient(Message.RecipientType.TO, new InternetAddress(to));
        message.setSubject(subject, "UTF-8");
        if (isHtml) {
            message.setContent(content, "text/html; charset=UTF-8");
        } else {
            message.setText(content, "UTF-8");
        }
        return message;
    }

    /**
     * Stores and logs a failure with every email address masked. Mail servers often repeat an address in
     * their reply, and log records are also forwarded to the panel.
     */
    private void recordFailure(String prefix, Exception failure) {
        String error = prefix + (isHostMismatch(failure) ? HOST_MISMATCH : maskAddresses(failure.getMessage()));
        lastError = error;
        LOGGER.log(Level.WARNING, "[UltiTools] " + error, maskAddresses(failure));
    }

    /** JavaMail has no exception type for this: it gives the reason only in the text of the direct cause. */
    private static boolean isHostMismatch(Exception failure) {
        return failure.getCause() instanceof IOException cause && cause.getMessage() != null
                && cause.getMessage().startsWith("Can't verify identity of server");
    }

    private static String maskAddresses(String text) {
        return text == null ? null : ADDRESS_LOCAL_PART.matcher(text).replaceAll("$1***$2");
    }

    /** Returns the failure itself when no text in its chain holds an address, otherwise a masked copy. */
    private static Throwable maskAddresses(Throwable failure) {
        Map<Throwable, Throwable> copies = new IdentityHashMap<>();
        Throwable copy = copyMasked(failure, copies);
        boolean unchanged = copies.keySet().stream()
                .allMatch(original -> Objects.equals(original.toString(), maskAddresses(original.toString())));
        return unchanged ? failure : copy;
    }

    private static Throwable copyMasked(Throwable original, Map<Throwable, Throwable> copies) {
        Throwable known = copies.get(original);
        if (known != null) {
            return known;
        }
        MaskedFailure copy = new MaskedFailure(original);
        copies.put(original, copy);
        if (original.getCause() != null) {
            copy.initCause(copyMasked(original.getCause(), copies));
        }
        for (Throwable suppressed : original.getSuppressed()) {
            copy.addSuppressed(copyMasked(suppressed, copies));
        }
        return copy;
    }

    /**
     * Stands in for a logged exception: same text and stack trace, addresses masked. The text comes from
     * {@code toString()} because {@code AddressException} adds the address there, not in its message.
     */
    private static final class MaskedFailure extends Exception {
        private static final long serialVersionUID = 1L;

        private MaskedFailure(Throwable original) {
            super(maskAddresses(original.toString()));
            setStackTrace(original.getStackTrace());
        }

        @Override
        public String toString() {
            return getMessage();
        }
    }

    /**
     * Simple email validation
     */
    private boolean isValidEmail(String email) {
        if (email == null || email.isEmpty()) {
            return false;
        }
        return email.matches("^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$");
    }

    /**
     * Build verification email HTML template
     */
    private String buildVerificationEmailTemplate(String code, String serverName, int expiryMinutes) {
        return "<!DOCTYPE html>\n" +
                "<html>\n" +
                "<head>\n" +
                "    <meta charset=\"UTF-8\">\n" +
                "    <style>\n" +
                "        body { font-family: 'Segoe UI', Arial, sans-serif; background-color: #f5f5f5; margin: 0; padding: 20px; }\n" +
                "        .container { max-width: 600px; margin: 0 auto; background-color: #ffffff; border-radius: 8px; overflow: hidden; box-shadow: 0 2px 10px rgba(0,0,0,0.1); }\n" +
                "        .header { background: linear-gradient(135deg, #667eea 0%, #764ba2 100%); color: white; padding: 30px; text-align: center; }\n" +
                "        .header h1 { margin: 0; font-size: 24px; }\n" +
                "        .content { padding: 40px 30px; text-align: center; }\n" +
                "        .code-box { background-color: #f8f9fa; border: 2px dashed #667eea; border-radius: 8px; padding: 20px; margin: 30px 0; }\n" +
                "        .code { font-size: 36px; font-weight: bold; color: #667eea; letter-spacing: 8px; font-family: monospace; }\n" +
                "        .message { color: #666; font-size: 14px; line-height: 1.6; }\n" +
                "        .warning { color: #e74c3c; font-size: 12px; margin-top: 20px; }\n" +
                "        .footer { background-color: #f8f9fa; padding: 20px; text-align: center; color: #999; font-size: 12px; }\n" +
                "    </style>\n" +
                "</head>\n" +
                "<body>\n" +
                "    <div class=\"container\">\n" +
                "        <div class=\"header\">\n" +
                "            <h1>" + escapeHtml(serverName) + "</h1>\n" +
                "        </div>\n" +
                "        <div class=\"content\">\n" +
                "            <p class=\"message\">您正在进行邮箱验证，请使用以下验证码：</p>\n" +
                "            <p class=\"message\">You are verifying your email. Please use the following code:</p>\n" +
                "            <div class=\"code-box\">\n" +
                "                <span class=\"code\">" + escapeHtml(code) + "</span>\n" +
                "            </div>\n" +
                "            <p class=\"message\">验证码有效期为 <strong>" + expiryMinutes + " 分钟</strong>。</p>\n" +
                "            <p class=\"message\">This code will expire in <strong>" + expiryMinutes + " minutes</strong>.</p>\n" +
                "            <p class=\"warning\">如果这不是您的操作，请忽略此邮件。</p>\n" +
                "            <p class=\"warning\">If you did not request this, please ignore this email.</p>\n" +
                "        </div>\n" +
                "        <div class=\"footer\">\n" +
                "            <p>此邮件由 UltiTools 自动发送，请勿直接回复。</p>\n" +
                "            <p>This email was automatically sent by UltiTools. Please do not reply.</p>\n" +
                "        </div>\n" +
                "    </div>\n" +
                "</body>\n" +
                "</html>";
    }

    /**
     * Escape HTML special characters
     */
    private String escapeHtml(String str) {
        if (str == null) return "";
        return str.replace("&", "&amp;")
                  .replace("<", "&lt;")
                  .replace(">", "&gt;")
                  .replace("\"", "&quot;")
                  .replace("'", "&#39;");
    }
}
