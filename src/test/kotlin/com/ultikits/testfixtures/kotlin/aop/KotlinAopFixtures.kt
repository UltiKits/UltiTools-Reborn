package com.ultikits.testfixtures.kotlin.aop

import com.ultikits.ultitools.annotations.Transactional

/** A Kotlin class with a class-level AOP annotation: final by default, so no proxy exists. */
@Transactional
class KotlinFinalTransactionalService {
    fun work(): String = "work"
}

/** An open class whose annotated method is still final, because Kotlin methods are final by default. */
open class KotlinFinalMethodTransactionalService {
    @Transactional
    fun work(): String = "work"
}

/** A suspend function that AOP cannot advise. */
open class KotlinSuspendTransactionalService {
    @Transactional
    suspend fun work(): String = "work"
}

/** A correctly declared open class and open method: the positive control. */
open class KotlinOpenTransactionalService {
    @Transactional
    open fun work(): String = "work"
}
