package com.ultikits.testfixtures.kotlin.injection

import com.ultikits.ultitools.annotations.Autowired

/** The dependency injected by the method fixtures. */
open class KotlinInjectedDependency(val label: String = "injected")

/** Superclass method injection: the base declaration must run before the subclass one. */
open class KotlinMethodInjectionBase {
    var baseDependency: KotlinInjectedDependency? = null

    /** Superclass injection: must run before the subclass declaration. */
    @Autowired
    fun injectBase(dependency: KotlinInjectedDependency) {
        baseDependency = dependency
    }
}

/** Subclass with its own injected method on top of the inherited one. */
class KotlinMethodInjectionComponent : KotlinMethodInjectionBase() {
    var ownDependency: KotlinInjectedDependency? = null
    var ownInvocationCount: Int = 0

    /** Subclass injection: runs once, after the inherited method. */
    @Autowired
    fun injectOwn(dependency: KotlinInjectedDependency) {
        ownDependency = dependency
        ownInvocationCount++
    }
}

/** A base method the subclass overrides without the annotation: it must not be injected. */
open class KotlinOverriddenBase {
    var calls: Int = 0

    /** Cancelled by the unannotated override in [KotlinOverriddenComponent]. */
    @Autowired
    open fun configure(dependency: KotlinInjectedDependency) {
        calls++
    }
}

/** Overrides [KotlinOverriddenBase.configure] without @Autowired. */
class KotlinOverriddenComponent : KotlinOverriddenBase() {
    override fun configure(dependency: KotlinInjectedDependency) {
        calls++
    }
}

/** An optional method dependency that is never registered: the method receives null. */
class KotlinOptionalMethodComponent {
    var optionalDependency: KotlinInjectedDependency? = KotlinInjectedDependency("placeholder")
    var invoked: Boolean = false

    /** Optional injection: receives null when no bean is registered. */
    @Autowired(required = false)
    fun injectOptional(dependency: KotlinInjectedDependency?) {
        this.optionalDependency = dependency
        invoked = true
    }
}

/** A required method dependency that is never registered. */
class KotlinRequiredMethodComponent {
    /** Required injection whose type is never registered, so the bean is refused. */
    @Autowired
    fun injectMissing(dependency: KotlinMissingInjectionDependency) {
        // Never reached: the container refuses the bean first.
    }
}

/** The missing type for [KotlinRequiredMethodComponent]. */
class KotlinMissingInjectionDependency

/** A method whose body throws, to prove the cause reaches the caller. */
class KotlinThrowingMethodComponent {
    /** Throws from the injected method to prove the cause reaches the caller. */
    @Autowired
    fun injectAndFail(dependency: KotlinInjectedDependency) {
        throw IllegalStateException("injected method failed")
    }
}
