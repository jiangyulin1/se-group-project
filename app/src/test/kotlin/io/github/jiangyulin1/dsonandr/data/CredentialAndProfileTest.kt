package io.github.jiangyulin1.dsonandr.data

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.jiangyulin1.dsonandr.core.model.ModelProfile
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class CredentialAndProfileTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val secure = context.getSharedPreferences("test-encrypted-provider", Context.MODE_PRIVATE)
    private val legacy = context.getSharedPreferences("test-legacy", Context.MODE_PRIVATE)
    private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).addCallback(AppDatabase.callbacks).allowMainThreadQueries().build()
    private val keys = EncryptedKeyStore({ secure }, legacy)
    private fun profile(id: String, url: String = "https://one.example") = ModelProfile(id,id,"custom",url,"test")

    @After fun close() { db.close(); secure.edit().clear().commit(); legacy.edit().clear().commit() }

    @Test fun unavailableEncryptionNeverWritesPlaintextOrDeletesLegacy() {
        legacy.edit().putString("key_old", "fake-legacy-key").commit()
        val broken = EncryptedKeyStore({ error("provider unavailable") }, legacy)
        assertThrows(KeyStorageException::class.java) { broken.saveApiKey("new", "https://one.example", "fake-new-key") }
        assertThrows(KeyStorageException::class.java) { broken.migrateLegacy("old", "https://one.example") }
        assertFalse(legacy.contains("key_new"))
        assertEquals("fake-legacy-key", legacy.getString("key_old", null))
    }

    @Test fun migrationDeletesPlaintextOnlyAfterEncryptedCommitAndBindsOrigin() {
        legacy.edit().putString("key_p", "fake-legacy-key").commit()
        val refusing = object : SharedPreferences by secure {
            override fun edit(): SharedPreferences.Editor {
                val editor = secure.edit()
                return object : SharedPreferences.Editor by editor {
                    override fun putString(key: String?, value: String?): SharedPreferences.Editor {
                        editor.putString(key, value)
                        return this
                    }
                    override fun remove(key: String?): SharedPreferences.Editor { editor.remove(key); return this }
                    override fun commit() = false
                }
            }
        }
        assertThrows(KeyStorageException::class.java) {
            EncryptedKeyStore({ refusing }, legacy).migrateLegacy("p", "https://one.example")
        }
        assertTrue(legacy.contains("key_p"))
        keys.migrateLegacy("p", "https://one.example")
        assertFalse(legacy.contains("key_p"))
        assertEquals("fake-legacy-key", keys.getApiKey("p", "https://one.example:443/v1"))
        assertEquals("", keys.getApiKey("p", "https://two.example"))
    }

    @Test fun independentProfilesActivateAtomicallyAndKeepTheirOwnCredentials() = runBlocking {
        val store = RoomModelProfileStore(db, keys)
        store.saveAndActivate(profile("one"), "fake-one", "https://one.example")
        store.saveAndActivate(profile("two", "https://two.example"), "fake-two", "https://two.example")
        assertEquals(2, store.list().size)
        assertEquals(1, store.list().count { it.isActive })
        assertEquals("fake-two", store.active(profile("default")).second)
        assertEquals("fake-one", store.activate("one").second)
        assertEquals(1, store.list().count { it.isActive })
        store.delete("one")
        assertEquals("", keys.getApiKey("one", "https://one.example"))
        assertEquals("two", store.active(profile("default")).first.id)
    }

    @Test fun failedKeyWriteRollsBackActivationAndProfileInsert() = runBlocking {
        RoomModelProfileStore(db, keys).saveAndActivate(profile("one"), "fake-one", "https://one.example")
        val broken = EncryptedKeyStore({ error("provider unavailable") }, legacy)
        val store = RoomModelProfileStore(db, broken)
        try {
            store.saveAndActivate(profile("two", "https://two.example"), "fake-two", "https://two.example")
            fail("expected secure storage failure")
        } catch (_: KeyStorageException) { }
        assertNull(db.modelProfileDao().getById("two"))
        assertEquals("one", db.modelProfileDao().getActive()!!.id)
        assertEquals("fake-one", RoomModelProfileStore(db,keys).load("one").second)
    }

    @Test fun mismatchedCredentialOriginIsRejectedBeforeWriting() = runBlocking {
        val store = RoomModelProfileStore(db, keys)
        try {
            store.saveAndActivate(profile("two", "https://two.example"), "fake-one", "https://one.example")
            fail("expected mismatched origin")
        } catch (_: IllegalArgumentException) { }
        assertTrue(store.list().isEmpty())
        assertTrue(secure.all.isEmpty())
    }

    @Test fun databaseFailureCannotReplaceTheOldCredentialVersionOrDeleteItsKey() = runBlocking {
        val store=RoomModelProfileStore(db,keys)
        store.saveAndActivate(profile("one"),"fake-original","https://one.example")
        db.openHelper.writableDatabase.execSQL("CREATE TRIGGER reject_profile_update BEFORE UPDATE ON model_profiles BEGIN SELECT RAISE(ABORT,'test database failure'); END")
        try {
            store.saveAndActivate(profile("one"),"fake-replacement","https://one.example")
            fail("expected SQL failure")
        } catch (_: android.database.sqlite.SQLiteException) { }
        assertEquals("fake-original",store.load("one").second)
        db.openHelper.writableDatabase.execSQL("DROP TRIGGER reject_profile_update")
        db.openHelper.writableDatabase.execSQL("CREATE TRIGGER reject_profile_delete BEFORE DELETE ON model_profiles BEGIN SELECT RAISE(ABORT,'test delete failure'); END")
        try { store.delete("one"); fail("expected delete failure") }
        catch (_: android.database.sqlite.SQLiteException) { }
        assertEquals("fake-original",store.load("one").second)
        assertNotNull(db.modelProfileDao().getById("one"))
    }
}
