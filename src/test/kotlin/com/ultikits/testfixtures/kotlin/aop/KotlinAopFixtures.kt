package com.ultikits.testfixtures.kotlin.aop

import com.ultikits.ultitools.annotations.Transactional

/** A Kotlin class with a class-level AOP annotation: final by default, so no proxy exists. */
@Transactional
class KotlinFinalTransactionalService {
    /** A final Kotlin method: the class itself is final, so no proxy can exist. */
    fun work(): String = "work"
}

/** An open class whose annotated method is still final, because Kotlin methods are final by default. */
open class KotlinFinalMethodTransactionalService {
    /** Final by Kotlin's default, so a proxy cannot override the annotated method. */
    @Transactional
    fun work(): String = "work"
}

/** A suspend function that AOP cannot advise. */
open class KotlinSuspendTransactionalService {
    /** Suspend advice is refused by SUSPEND_METHOD rather than silently skipped. */
    @Transactional
    suspend fun work(): String = "work"
}

/** A correctly declared open class and open method: the positive control. */
open class KotlinOpenTransactionalService {
    /** The supported shape: an open class with an open annotated method. */
    @Transactional
    open fun work(): String = "work"
}
