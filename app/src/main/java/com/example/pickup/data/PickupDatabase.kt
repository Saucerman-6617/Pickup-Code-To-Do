package com.example.pickup.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(entities = [PickupItem::class], version = 2, exportSchema = false)
abstract class PickupDatabase : RoomDatabase() {

    abstract fun pickupDao(): PickupDao

    companion object {
        @Volatile
        private var instance: PickupDatabase? = null

        fun get(context: Context): PickupDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    PickupDatabase::class.java,
                    "pickup.db"
                )
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build().also { instance = it }
            }
    }
}
