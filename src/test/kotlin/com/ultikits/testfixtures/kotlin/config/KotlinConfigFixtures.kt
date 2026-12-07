package com.ultikits.testfixtures.kotlin.config

import com.ultikits.ultitools.abstracts.AbstractConfigEntity
import com.ultikits.ultitools.annotations.ConfigEntity
import com.ultikits.ultitools.annotations.ConfigEntry

/** A Kotlin object configuration entity: registration must bind to its INSTANCE. */
@ConfigEntity("kotlin/object-config.yml")
object KotlinObjectConfig : AbstractConfigEntity("kotlin/object-config.yml") {
    @ConfigEntry
    var greeting: String = "hello"

    @ConfigEntry
    var retries: Int = 3
}
