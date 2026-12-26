package com.skystormer.skysmapshapes

import com.google.gson.JsonParser
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** A hook into another mod costs only itself when that mod changes. */
class HooksTest {

    private fun config(name: String) =
        JsonParser.parseString(javaClass.getResourceAsStream("/$name")!!.reader().use { it.readText() }).asJsonObject

    @Test
    fun onlyTheHooksIntoTheGameItselfAreRequired() {
        val configs = config("fabric.mod.json").getAsJsonArray("mixins").map { it.asString }
        assertTrue("skysmapshapes.xaero.mixins.json" in configs)
        for (name in configs) {
            val json = config(name)
            if (!json.get("required").asBoolean) continue
            for (mixin in json.getAsJsonArray("client").map { it.asString }) {
                val hook = javaClass.classLoader.getResourceAsStream(json.get("package").asString.replace('.', '/') + "/$mixin.class")!!.use { it.readBytes() }
                assertFalse("xaero" in String(hook, Charsets.ISO_8859_1), "$mixin hooks into Xaero's map, and would stop it opening")
            }
        }
    }
}
