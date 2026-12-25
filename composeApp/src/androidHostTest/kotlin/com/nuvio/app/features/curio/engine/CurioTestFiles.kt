package com.nuvio.app.features.curio.engine

import java.io.File

/** A real file, as the engine reads one. */
class TestFile(private val file: File) : CurioFile {
    override fun read(): String? = file.takeIf { it.isFile }?.readText()
    override fun write(text: String) { file.parentFile?.mkdirs(); file.writeText(text) }
    override fun delete() { file.delete() }
}

class TestFolder(private val dir: File) : CurioFolder {
    override fun file(name: String): CurioFile = TestFile(File(dir, name))
}
