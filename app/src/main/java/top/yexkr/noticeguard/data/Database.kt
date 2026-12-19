package top.yexkr.noticeguard.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

enum class State { PENDING, REMINDING, SWIPED, ACKED, EXPIRED }
enum class Source { NOTIF_ACTION, APP_LIST, WIDGET, OTHER }
enum class Policy { TITLE, MERGE, ARCHIVE, DROP }
enum class Delivery { NEW, UPDATE, SUMMARY }
enum class Mode { SOUND, VIBRATE, SOUND_ONLY, SILENT }
enum class Kind { INCLUDE, EXCLUDE, IGNORE_APP, IGNORE_CONVERSATION }
enum class Handling { REMIND, ARCHIVE, IGNORE }

@Entity
data class MonitoredApp(
    @PrimaryKey val pkg: String, val label: String, val enabled: Boolean = false,
    val minutes: Int? = null, val bypass: Boolean = false, val sound: String? = null,
    val policy: Policy? = null, val vibration: Int = 0, val enabledAt: Long? = null,
    val delivery: Delivery? = null, val mode: Mode? = null,
    @ColumnInfo(defaultValue = "'REMIND'") val unmatched: Handling = Handling.REMIND,
    val backoff: Boolean? = null,
)

@Entity(primaryKeys = ["pkg", "sender"])
data class Contact(
    val pkg: String, val sender: String, val display: String? = null,
    val handling: Handling? = Handling.REMIND, val minutes: Int? = null,
    val delivery: Delivery? = null, val mode: Mode? = null,
    val bypass: Boolean? = null, val backoff: Boolean? = null,
)

@Entity(indices = [Index("appPkg", "state"), Index("state", "nextRemindAt"), Index("notifyKey")])
data class Record(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val appPkg: String, val appLabel: String, val notifyKey: String, val conversation: String,
    val sender: String?, val alias: String?, val isGroup: Boolean, val isSummary: Boolean,
    val title: String, val text: String, val bigText: String, val body: String,
    val msgCount: Int = 1, val postAt: Long, val updatedAt: Long = postAt,
    val state: State = State.PENDING, val ackAt: Long? = null, val ackSource: Source? = null,
    val remindCount: Int = 0, val lastRemindAt: Long? = null, val nextRemindAt: Long? = null,
    val notificationId: Int? = null,
    val mergedUnknown: Boolean = false, val test: Boolean = false,
) {
    val name get() = alias ?: sender ?: title.ifBlank { "未知发送人" }
}

// Different source keys can share an active contact or unknown-sender aggregate.
@Entity(foreignKeys = [ForeignKey(entity = Record::class, parentColumns = ["id"],
    childColumns = ["recordId"], onDelete = ForeignKey.CASCADE)], indices = [Index("recordId")])
data class Origin(@PrimaryKey val key: String, val recordId: Long, val posted: Long)

@Fts4(contentEntity = Record::class, tokenizer = FtsOptions.TOKENIZER_UNICODE61)
@Entity
data class Search(val appLabel: String, val title: String, val sender: String?, val alias: String?, val body: String)

@Entity
data class Rule(
    @PrimaryKey(autoGenerate = true) val id: Long = 0, val kind: Kind,
    val pattern: String, val pkg: String? = null, val contact: String? = null,
    val display: String? = null,
)

@Entity
data class Event(@PrimaryKey(autoGenerate = true) val id: Long = 0, val time: Long,
                 val pkg: String, val reason: Int?, val decision: String)

private const val ACTIVE = "state IN ('PENDING','REMINDING','SWIPED')"
private const val PENDING = "SELECT * FROM Record WHERE $ACTIVE ORDER BY updatedAt DESC, id DESC"

@Dao
interface GuardDao {
    @Query(PENDING) fun pending(): Flow<List<Record>>
    @Query(PENDING) suspend fun active(): List<Record>
    @Query("SELECT * FROM Record WHERE id=:id") suspend fun record(id: Long): Record?
    @Query("SELECT * FROM Origin WHERE `key`=:key") suspend fun origin(key: String): Origin?
    @Query("SELECT * FROM Record WHERE appPkg=:pkg AND mergedUnknown=1 AND $ACTIVE LIMIT 1")
    suspend fun unknown(pkg: String): Record?
    @Query("SELECT * FROM Record WHERE appPkg=:pkg AND sender=:sender AND test=0 AND $ACTIVE ORDER BY updatedAt DESC, id DESC LIMIT 1")
    suspend fun activeContact(pkg: String, sender: String): Record?
    @Insert suspend fun insert(record: Record): Long
    @Update suspend fun update(record: Record)
    @Upsert suspend fun link(origin: Origin)

    @Query("DELETE FROM Record WHERE updatedAt<=:cutoff AND NOT ($ACTIVE)") suspend fun purge(cutoff: Long)
    @Query("SELECT MIN(updatedAt) FROM Record WHERE NOT ($ACTIVE)") suspend fun oldest(): Long?

    @Query("""SELECT * FROM Record WHERE state=:state AND (:pkg IS NULL OR appPkg=:pkg)
        AND updatedAt BETWEEN :start AND :end AND (:term='' OR id IN
        (SELECT rowid FROM Search WHERE Search MATCH :query) OR
        instr(lower(appLabel || title || ifnull(sender,'') || ifnull(alias,'') || body),lower(:term))>0)
        ORDER BY updatedAt DESC LIMIT :limit""")
    fun history(state: State, pkg: String?, start: Long, end: Long, term: String, query: String, limit: Int): Flow<List<Record>>

    @Query("SELECT * FROM MonitoredApp ORDER BY pkg IN ('com.tencent.mm','com.tencent.mobileqq') DESC,label")
    fun apps(): Flow<List<MonitoredApp>>
    @Query("SELECT * FROM MonitoredApp WHERE pkg=:pkg") suspend fun app(pkg: String): MonitoredApp?
    @Upsert suspend fun save(app: MonitoredApp)
    @Query("SELECT * FROM Contact WHERE pkg=:pkg ORDER BY sender") fun contacts(pkg: String): Flow<List<Contact>>
    @Query("SELECT * FROM Contact") suspend fun allContacts(): List<Contact>
    @Upsert suspend fun save(contact: Contact)
    @Delete suspend fun delete(contact: Contact)
    @Query("SELECT * FROM Rule ORDER BY id DESC") fun rules(): Flow<List<Rule>>
    @Insert suspend fun add(rule: Rule)
    @Delete suspend fun delete(rule: Rule)
    @Insert suspend fun log(event: Event)
    @Query("DELETE FROM Event WHERE id <= (SELECT MAX(id)-2000 FROM Event)") suspend fun trim()
    @Query("SELECT * FROM Event ORDER BY id DESC LIMIT 50") fun events(): Flow<List<Event>>
}

@Database(entities = [MonitoredApp::class, Contact::class, Record::class, Origin::class, Search::class, Rule::class, Event::class],
    version = 4, autoMigrations = [AutoMigration(from = 3, to = 4, spec = GuardDb.ContactSettings::class)])
abstract class GuardDb : RoomDatabase() {
    @DeleteColumn(tableName = "Record", columnName = "important")
    @DeleteColumn(tableName = "Rule", columnName = "important")
    class ContactSettings : androidx.room.migration.AutoMigrationSpec {
        override fun onPostMigrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
            db.execSQL("""INSERT OR IGNORE INTO Contact(pkg,sender,display,handling)
                SELECT a.pkg,r.pattern,r.display,'REMIND' FROM Rule r JOIN MonitoredApp a ON r.pkg IS NULL OR r.pkg=a.pkg
                WHERE r.kind='CONTACT' ORDER BY r.pkg IS NULL, r.id DESC""")
            db.execSQL("DELETE FROM Rule WHERE kind='CONTACT'")
        }
    }

    companion object {
        val upgrade = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE MonitoredApp ADD COLUMN policy TEXT")
            }
        }
        val reminderOptions = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE MonitoredApp ADD COLUMN delivery TEXT")
                db.execSQL("ALTER TABLE MonitoredApp ADD COLUMN mode TEXT")
                db.execSQL("ALTER TABLE Record ADD COLUMN notificationId INTEGER")
            }
        }
    }
    abstract fun dao(): GuardDao
}
