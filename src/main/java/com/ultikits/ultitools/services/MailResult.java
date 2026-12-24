package com.ultikits.ultitools.services;

/**
 * What happened to a mail sent through {@link GameMailService} by UUID. Only {@link #SENT} means that
 * the mail was stored. For every other value nothing was stored and any attached items still belong to
 * the sender.
 *
 * <p>Later versions may add values, so handle the ones you do not list like {@link #REFUSED}.
 *
 * @since 7.10.0
 */
public enum MailResult {
    /** The mail was stored for the receiver. */
    SENT,
    /** No mail service is installed, or it is not working at the moment. */
    UNAVAILABLE,
    /** The mail service cannot find the receiver. */
    UNKNOWN_RECEIVER,
    /** The receiver's mailbox has no room. */
    MAILBOX_FULL,
    /** The mail service does not accept the attached items. */
    ATTACHMENTS_REFUSED,
    /** The mail service did not accept the mail, for another reason or without giving one. */
    REFUSED
}
