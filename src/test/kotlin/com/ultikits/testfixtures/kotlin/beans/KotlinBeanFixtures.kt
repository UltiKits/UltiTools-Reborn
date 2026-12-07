package com.ultikits.testfixtures.kotlin.beans

import com.ultikits.ultitools.annotations.Bean
import com.ultikits.ultitools.annotations.Component
import com.ultikits.ultitools.annotations.Configuration

/** A scanned Kotlin object component: the container must return its INSTANCE, never a copy. */
@Component
object KotlinObjectComponent {
    const val LABEL = "kotlin-object-component"

    val state: MutableList<String> = mutableListOf()
}

/** A dependency for the open component below. */
class KotlinBeanDependency(val label: String = "bean-dependency")

/** An ordinary open Kotlin class, scanned next to the object component. */
@Component
open class KotlinOpenComponent {
    var dependency: KotlinBeanDependency? = null
}

/** A Kotlin object configuration whose @Bean method must run exactly once. */
@Configuration
object KotlinObjectConfiguration {
    val constructions: MutableList<String> = mutableListOf()

    /** Records each invocation so the test can prove the factory ran once. */
    @Bean
    fun kotlinConfiguredBean(): KotlinConfiguredBean {
        constructions.add("kotlinConfiguredBean")
        return KotlinConfiguredBean()
    }
}

/** The bean produced by [KotlinObjectConfiguration]. */
class KotlinConfiguredBean
