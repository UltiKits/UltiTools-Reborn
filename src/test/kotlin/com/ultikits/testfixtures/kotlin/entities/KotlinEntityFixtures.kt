package com.ultikits.testfixtures.kotlin.entities

import com.ultikits.ultitools.abstracts.data.BaseDataEntity
import com.ultikits.ultitools.annotations.Column
import com.ultikits.ultitools.annotations.Table

/** The supported Kotlin entity shape: mutable properties with defaults and an implicit no-arg constructor. */
@Table("ulti_kotlin_valid")
class KotlinValidEntity : BaseDataEntity<String>() {
    @Column("label")
    var label: String = ""
}

/** A `val` property compiles to a final field, which the update path cannot copy. */
@Table("ulti_kotlin_value")
class KotlinValEntity : BaseDataEntity<String>() {
    @Column("label")
    val label: String = ""
}

/** No no-arg constructor: Gson would bypass the primary constructor and its defaults. */
@Table("ulti_kotlin_primary_constructor")
class KotlinPrimaryConstructorEntity(
    @Column("label") var label: String
) : BaseDataEntity<String>()

/** A lateinit `var` is a mutable field, so this shape stays supported. */
@Table("ulti_kotlin_lateinit")
class KotlinLateinitEntity : BaseDataEntity<String>() {
    @Column("label")
    lateinit var label: String
}

/** An object declaration cannot be a data entity: its constructor is private. */
@Table("ulti_kotlin_object_entity")
object KotlinObjectEntity : BaseDataEntity<String>()
