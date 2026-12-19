package top.yexkr.noticeguard

import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import top.yexkr.noticeguard.data.GuardDb

class MigrationTest {
    @get:Rule val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), GuardDb::class.java)

    @Test fun addPerAppPolicyWithoutLosingWhitelist() {
        val name = "migration-test.db"
        helper.createDatabase(name, 1).apply {
            execSQL("INSERT INTO MonitoredApp(pkg,label,enabled,bypass,vibration) VALUES('a.b','测试',1,0,0)")
            close()
        }
        helper.runMigrationsAndValidate(name, 4, true, GuardDb.upgrade, GuardDb.reminderOptions).apply {
            query("SELECT enabled,policy,delivery,mode,unmatched,backoff FROM MonitoredApp WHERE pkg='a.b'").use {
                assertTrue(it.moveToFirst())
                assertEquals(1, it.getInt(0))
                assertTrue(it.isNull(1))
                assertTrue(it.isNull(2))
                assertTrue(it.isNull(3))
                assertEquals("REMIND", it.getString(4))
                assertTrue(it.isNull(5))
            }
            close()
        }
    }
}
