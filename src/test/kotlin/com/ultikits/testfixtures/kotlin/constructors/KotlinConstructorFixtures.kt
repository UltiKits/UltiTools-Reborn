package com.ultikits.testfixtures.kotlin.constructors

import com.ultikits.ultitools.annotations.Autowired

/** A dependency with only default arguments; Kotlin emits a real no-arg constructor too. */
open class KotlinDependency(val label: String = "dependency") {
    override fun toString(): String = "KotlinDependency($label)"
}

/**
 * Partial default arguments: only [name] has a default, so Kotlin emits the real
 * (KotlinDependency) constructor plus a synthetic bridge with four parameters - and no no-arg
 * constructor. Selecting the widest constructor would pick the bridge.
 */
class KotlinPartialDefaultsComponent(val dependency: KotlinDependency, val name: String = "partial")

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
