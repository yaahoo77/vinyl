package pl.winyl.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Baza z etapu 1 jest już na telefonie użytkownika, więc nowa wersja nie może jej zgubić. */
@RunWith(AndroidJUnit4::class)
class MigrationTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun `kolekcja z etapu 1 przechodzi do nowej bazy`() = runBlocking {
        createVersion1()
        val db = Room.databaseBuilder(context, WinylDb::class.java, NAME).build()
        val record = Library(db).records.first().single()
        db.close()
        assertEquals("Płyta", record.album.title)
        assertEquals(listOf("t1"), record.album.tracks.map { it.uri })
        assertEquals(listOf(9L), record.plays.map { it.atMs })
        assertTrue(record.learned.isEmpty())
    }

    /** Dokładnie z eksportu schematu, który powstał przy budowaniu etapu 1. */
    private fun createVersion1() {
        val schema = Json.parseToJsonElement(File("schemas/pl.winyl.data.WinylDb/1.json").readText())
            .jsonObject.getValue("database").jsonObject
        val file = context.getDatabasePath(NAME).apply { parentFile?.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            for (entity in schema.getValue("entities").jsonArray.map { it.jsonObject }) {
                val table = entity.getValue("tableName").jsonPrimitive.content
                val indices = entity["indices"]?.jsonArray.orEmpty().map { it.jsonObject }
                for (statement in listOf(entity) + indices) {
                    db.execSQL(statement.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                }
            }
            schema.getValue("setupQueries").jsonArray.forEach { db.execSQL(it.jsonPrimitive.content) }
            db.execSQL("INSERT INTO albums VALUES ('a', 'spotify:album:a', 'Płyta', 'Zespół', NULL, NULL, 1)")
            db.execSQL("INSERT INTO tracks VALUES ('a', 0, 't1', 'Utwór', 1000, 'A')")
            db.execSQL("INSERT INTO plays (albumId, side, playedAtMs) VALUES ('a', 'A', 9)")
            db.version = 1
        }
    }

    private companion object {
        const val NAME = "migracja.db"
    }
}
