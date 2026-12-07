package com.ultikits.testfixtures.kotlin.constructors

import com.ultikits.ultitools.annotations.Autowired

/** A dependency with only default arguments; Kotlin emits a real no-arg constructor too. */
open class KotlinDependency(val label: String = "dependency") {
    override fun toString(): String = "KotlinDependency($label)"
}

/** A second injectable type, itself all-default so it is constructible without arguments. */
class KotlinDefaultedParam(val tag: String = "tag")

/**
 * Partial default arguments: only [extra] has a default, so Kotlin emits the real
 * (KotlinDependency, KotlinDefaultedParam) constructor plus a synthetic bridge with four
 * parameters - and no no-arg constructor. Selecting the widest constructor would pick the bridge,
 * whose DefaultConstructorMarker parameter cannot be resolved.
 */
class KotlinPartialDefaultsComponent(
    val dependency: KotlinDependency,
    val extra: KotlinDefaultedParam = KotlinDefaultedParam()
)

/** A constructor explicitly marked @Autowired. */
class KotlinAutowiredConstructorComponent @Autowired constructor(val dependency: KotlinDependency) {
    var constructed: Boolean = true
}

/** More than one real constructor; only the KotlinDependency one can be satisfied. */
class KotlinMultipleConstructorsComponent {
    val dependency: KotlinDependency?
    val value: String

    constructor(dependency: KotlinDependency) {
        this.dependency = dependency
        this.value = "dependency"
    }

    constructor(value: String) {
        this.dependency = null
        this.value = value
    }
}

/** Two @Autowired constructors: an ambiguous declaration the container must refuse. */
class KotlinAmbiguousAutowiredComponent {
    val value: String

    @Autowired
    constructor(dependency: KotlinDependency) {
        this.value = "dependency:" + dependency.label
    }

    @Autowired
    constructor(value: String) {
        this.value = value
    }
}

/** A missing dependency type, never registered by the tests. */
class KotlinMissingDependency

/** One constructor whose only parameter cannot be resolved. */
class KotlinUnresolvableComponent(val missing: KotlinMissingDependency)

/** Two constructors, neither satisfiable: the failure must describe both candidates. */
class KotlinMultipleUnresolvableComponent {
    constructor(first: KotlinMissingDependency)

    constructor(second: KotlinOtherMissingDependency)
}

/** The second missing type, so the two constructors above have distinct signatures. */
class KotlinOtherMissingDependency

/** Two parameters supplied explicitly through registerBean(Class, Object...). */
class KotlinExplicitArgumentsComponent(val dependency: KotlinDependency, val name: String)

/** A no-arg constructor next to a parameterized one: the no-arg path must keep winning. */
class KotlinNoArgPreferenceComponent {
    var constructedBy: String = "no-arg"

    constructor()

    constructor(dependency: KotlinDependency) {
        constructedBy = "dependency:" + dependency.label
    }
}
