package com.ultikits.ultitools.exceptions;

/**
 * Thrown when the commit of a SQLite or MySQL transaction failed, which does not tell whether the
 * writes of that transaction are stored. The database may have applied the commit before the failure
 * reached the framework, for example when a MySQL connection broke before the answer arrived.
 * <p>
 * <b>Do not treat it as "not written"</b>, and do not simply run the work again. Either read the data
 * again and decide, or make the work safe to repeat: choose an id before the transaction, store a row
 * with that id in the same transaction through
 * {@link com.ultikits.ultitools.interfaces.DataOperator#insertIfAbsent}, and do the rest only if that
 * row was created. The second way is safer on MySQL, because a server that is still finishing the lost
 * commit can hide its writes from a read made right afterwards.
 * <pre>{@code
 * String paymentId = UUID.randomUUID().toString(); // The same id for every attempt.
 * try {
 *     pay(paymentId);
 * } catch (CommitOutcomeUnknownException e) {
 *     pay(paymentId); // Does nothing if the first attempt was stored.
 * }
 *
 * void pay(String paymentId) {
 *     payments.transaction(() -> {
 *         if (payments.insertIfAbsent(new Payment(paymentId)).created()) {
 *             // ... the other writes of this payment
 *         }
 *     });
 * }
 * }</pre>
 * It comes from every call that commits a transaction: {@code DataOperator#transaction} and
 * {@code writeTransaction}, a {@link com.ultikits.ultitools.annotations.Transactional} method, and
 * {@code insertAll}, {@code updateAll} and {@code Query#delete()} when they are not part of a larger
 * transaction. It is about the transaction whose commit failed. If that transaction ran inside another one
 * ({@code REQUIRES_NEW}), the outer transaction still commits or rolls back by its own rules.
 * {@code Query#delete()} commits in batches, so earlier batches are stored.
 * <p>
 * <b>The promise goes one way.</b> This exception means "unknown". Any other exception does not mean
 * "not written":
 * <ul>
 *   <li>A single write outside a transaction can lose its connection after the database stored the
 *       row. It throws an ordinary {@link DataAccessException}. Only {@code insertIfAbsent} reports
 *       that case, as {@code UNKNOWN}. To get this exception, put the write in a transaction.</li>
 *   <li>The JSON backend never throws it. A JSON commit whose journal record cannot be written throws
 *       an ordinary {@link DataAccessException} and stores nothing.</li>
 *   <li>A third-party {@code TransactionManager} or {@code DataOperator} throws it only if its author
 *       chose to.</li>
 * </ul>
 * The database can also have refused the commit and stored nothing, which is the usual case on SQLite.
 * This exception does not tell the two apart.
 * <p>
 * The error code is {@link ErrorCode#TRANSACTION_FAILED}, as it was before this type existed, so code
 * that catches {@link DataAccessException} keeps working. The cause is the driver's exception.
 *
 * @since 7.10.0
 */
public class CommitOutcomeUnknownException extends DataAccessException {

    /**
     * Creates the exception. Useful to simulate a lost commit in a test of code that handles it.
     *
     * @param message the error message
     * @param cause   the failure of the commit
     */
    public CommitOutcomeUnknownException(String message, Throwable cause) {
        super(ErrorCode.TRANSACTION_FAILED, message, cause);
    }
}
