package com.aleksejeei.amini.data.local.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.aleksejeei.amini.data.local.dao.ChatDao
import com.aleksejeei.amini.data.local.dao.MessageDao
import com.aleksejeei.amini.data.local.dao.OutboxDao
import com.aleksejeei.amini.data.local.dao.RecoveryStateDao
import com.aleksejeei.amini.data.local.dao.SyncStateDao
import com.aleksejeei.amini.data.local.dao.TrustedKeyDao
import com.aleksejeei.amini.data.local.dao.UserDao
import com.aleksejeei.amini.data.local.entity.ChatEntity
import com.aleksejeei.amini.data.local.entity.ChatMemberEntity
import com.aleksejeei.amini.data.local.entity.MessageEntity
import com.aleksejeei.amini.data.local.entity.OutboxEntity
import com.aleksejeei.amini.data.local.entity.RecoveryPendingKeyEntity
import com.aleksejeei.amini.data.local.entity.RecoveryStateEntity
import com.aleksejeei.amini.data.local.entity.SyncStateEntity
import com.aleksejeei.amini.data.local.entity.TrustedKeyEntity
import com.aleksejeei.amini.data.local.entity.UserEntity

@Database(
    entities = [
        ChatEntity::class,
        ChatMemberEntity::class,
        UserEntity::class,
        MessageEntity::class,
        OutboxEntity::class,
        TrustedKeyEntity::class,
        SyncStateEntity::class,
        RecoveryStateEntity::class,
        RecoveryPendingKeyEntity::class,
    ],
    version = 5,
    exportSchema = true,
)
abstract class AminiDatabase : RoomDatabase() {
    abstract fun chatDao(): ChatDao
    abstract fun messageDao(): MessageDao
    abstract fun outboxDao(): OutboxDao
    abstract fun userDao(): UserDao
    abstract fun trustedKeyDao(): TrustedKeyDao
    abstract fun syncStateDao(): SyncStateDao
    abstract fun recoveryStateDao(): RecoveryStateDao

    companion object {
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `recovery_states` (`ownerKey` TEXT NOT NULL, `sourceDeviceId` TEXT NOT NULL, `targetDeviceId` TEXT NOT NULL, `targetFingerprint` TEXT NOT NULL, `lastSeq` INTEGER NOT NULL, `completed` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`ownerKey`, `sourceDeviceId`, `targetDeviceId`, `targetFingerprint`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `recovery_pending_keys` (`ownerKey` TEXT NOT NULL, `sourceDeviceId` TEXT NOT NULL, `targetDeviceId` TEXT NOT NULL, `messageId` TEXT NOT NULL, `keyBase64` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`ownerKey`, `sourceDeviceId`, `targetDeviceId`, `messageId`))",
                )
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `trusted_keys` ADD COLUMN `publicKey` TEXT NOT NULL DEFAULT ''")
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `messages_new` (`ownerKey` TEXT NOT NULL, `clientMsgId` TEXT NOT NULL, `serverId` TEXT, `chatId` TEXT NOT NULL, `senderId` TEXT, `senderDeviceId` TEXT NOT NULL, `seq` INTEGER NOT NULL, `type` TEXT NOT NULL, `protectedPayload` TEXT, `available` INTEGER NOT NULL, `deliveryStatus` TEXT NOT NULL, `sendState` TEXT NOT NULL, `mentionsJson` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `isMine` INTEGER NOT NULL, `decryptionError` TEXT, PRIMARY KEY(`ownerKey`, `senderDeviceId`, `clientMsgId`))",
                )
                db.execSQL(
                    "INSERT OR IGNORE INTO `messages_new` (`ownerKey`, `clientMsgId`, `serverId`, `chatId`, `senderId`, `senderDeviceId`, `seq`, `type`, `protectedPayload`, `available`, `deliveryStatus`, `sendState`, `mentionsJson`, `createdAt`, `isMine`, `decryptionError`) SELECT `ownerKey`, `clientMsgId`, `serverId`, `chatId`, `senderId`, COALESCE(`senderDeviceId`, ''), `seq`, `type`, `protectedPayload`, `available`, `deliveryStatus`, `sendState`, `mentionsJson`, `createdAt`, `isMine`, `decryptionError` FROM `messages`",
                )
                db.execSQL("DROP TABLE `messages`")
                db.execSQL("ALTER TABLE `messages_new` RENAME TO `messages`")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_messages_ownerKey_serverId` ON `messages` (`ownerKey`, `serverId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_messages_ownerKey_chatId_seq` ON `messages` (`ownerKey`, `chatId`, `seq`)")
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `outbox` ADD COLUMN `senderDeviceId` TEXT NOT NULL DEFAULT ''")
                db.execSQL(
                    "UPDATE `outbox` SET `senderDeviceId` = COALESCE((SELECT `senderDeviceId` FROM `messages` WHERE `messages`.`ownerKey` = `outbox`.`ownerKey` AND `messages`.`clientMsgId` = `outbox`.`clientMsgId` AND `messages`.`isMine` = 1 LIMIT 1), '')",
                )
                db.execSQL("DELETE FROM `outbox` WHERE `senderDeviceId` = ''")
            }
        }

        fun build(context: Context): AminiDatabase =
            Room.databaseBuilder(context.applicationContext, AminiDatabase::class.java, "amini.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
                .build()
    }
}
