package top.yexkr.noticeguard

import android.content.Context
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.yexkr.noticeguard.data.GuardDb
import top.yexkr.noticeguard.data.Handling
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SchemaTest {
    @Test fun openV1WithRealRoomAndKeepUserData() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "before-upgrade.db"
        // Local JVM tests don't merge androidTest assets. Recreate the old file from Room's export.
        val schema = File("schemas/${GuardDb::class.java.name}/1.json").readText()
        val entities = JSONObject(schema).getJSONObject("database").getJSONArray("entities")
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { db ->
            repeat(entities.length()) { i ->
                val entity = entities.getJSONObject(i)
                fun create(obj: JSONObject) = db.execSQL(obj.getString("createSql")
                    .replace("\${TABLE_NAME}", entity.getString("tableName")))
                create(entity)
                entity.optJSONArray("indices")?.let { indexes ->
                    repeat(indexes.length()) { create(indexes.getJSONObject(it)) }
                }
                entity.optJSONArray("contentSyncTriggers")?.let { triggers ->
                    repeat(triggers.length()) { db.execSQL(triggers.getString(it)) }
                }
            }
            db.execSQL("INSERT INTO MonitoredApp(pkg,label,enabled,bypass,vibration) VALUES('a.b','测试',1,0,0)")
            db.execSQL("INSERT INTO Rule(kind,pattern,pkg,display,important) VALUES('CONTACT','小周','a.b','同事',0)")
            db.execSQL("INSERT INTO Rule(kind,pattern,display,important) VALUES('CONTACT','小周','通用名',0)")
            db.version = 1
        }
        val upgraded = Room.databaseBuilder(context, GuardDb::class.java, name).addMigrations(GuardDb.upgrade, GuardDb.reminderOptions).build()
        try {
            val app = upgraded.dao().app("a.b")!!
            assertTrue(app.enabled)
            assertNull(app.policy)
            assertNull(app.delivery)
            assertNull(app.mode)
            assertEquals(Handling.REMIND, app.unmatched)
            assertNull(app.backoff)
            val contact = upgraded.dao().allContacts().single()
            assertEquals("a.b", contact.pkg)
            assertEquals("同事", contact.display)
            assertEquals(Handling.REMIND, contact.handling)
        } finally {
            upgraded.close()
        }
    }
}
