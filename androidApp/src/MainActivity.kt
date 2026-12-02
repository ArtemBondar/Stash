package org.example.stash

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver

class MainActivity : ComponentActivity() {
    private val database by lazy {
        Room.databaseBuilder<StashDatabase>(applicationContext, getDatabasePath("stash.db").absolutePath)
            .setDriver(BundledSQLiteDriver()).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11).build()
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { App(androidx.compose.runtime.remember(database) { RoomCaptureStore(database) }) }
    }
    override fun onDestroy() {
        super.onDestroy()
        database.close()
    }
}
