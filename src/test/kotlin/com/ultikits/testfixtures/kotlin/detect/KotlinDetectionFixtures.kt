package com.ultikits.testfixtures.kotlin.detect

/** A plain Kotlin class, used to prove metadata detection does not need kotlin-stdlib. */
class KotlinDetectedClass

/** A Kotlin object declaration: one INSTANCE field, private constructor. */
object KotlinDetectedObject {
    const val LABEL = "kotlin-object"
}

/** Every parameter has a default, so Kotlin emits a real no-arg constructor as well as a bridge. */
class KotlinDefaultArguments(val first: String = "first", val second: Int = 1)

/** A suspend function compiles to a method with a trailing Continuation parameter. */
class KotlinSuspendFunction {
    /** Suspends to prove the trailing Continuation parameter is detectable. */
    suspend fun work(): String = "done"
}

/** A Kotlin enum, which is also a Kotlin declaration. */
enum class KotlinDetectedEnum { ONLY }

/** A delegated property compiles to a `label$delegate` field. */
class KotlinDelegatedProperty {
    var label: String by kotlin.properties.Delegates.observable("") { _, _, _ -> }
}

/** A Java-shaped class that exposes no Kotlin metadata. */
class JavaShapedCounter {
    var count: Int = 0
}
