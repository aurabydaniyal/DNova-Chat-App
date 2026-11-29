package com.example.dnova.data.db;

import android.content.Context;

import androidx.room.Database;
import androidx.room.Room;
import androidx.room.RoomDatabase;

import com.example.dnova.data.db.dao.ConversationDao;
import com.example.dnova.data.db.dao.DiagnosticLogDao;
import com.example.dnova.data.db.dao.FileTransferDao;
import com.example.dnova.data.db.dao.LocalIdentityDao;
import com.example.dnova.data.db.dao.MessageDao;
import com.example.dnova.data.db.dao.PeerDao;
import com.example.dnova.data.db.entity.ConversationEntity;
import com.example.dnova.data.db.entity.DiagnosticLogEntity;
import com.example.dnova.data.db.entity.FileTransferEntity;
import com.example.dnova.data.db.entity.LocalIdentityEntity;
import com.example.dnova.data.db.entity.MessageEntity;
import com.example.dnova.data.db.entity.PeerEntity;

/**
 * Local SQLite database managed via Room.
 * Schema v1 exported to `app/schemas/` for safe future migrations.
 * Never stores raw private keys, Bearer tokens, WireGuard private keys, or large file blobs.
 */
@Database(
        entities = {
                LocalIdentityEntity.class,
                PeerEntity.class,
                ConversationEntity.class,
                MessageEntity.class,
                FileTransferEntity.class,
                DiagnosticLogEntity.class
        },
        version = 1,
        exportSchema = true
)
public abstract class DnovaDatabase extends RoomDatabase {

    public static final String DB_NAME = "dnova.db";

    public abstract LocalIdentityDao localIdentityDao();

    public abstract PeerDao peerDao();

    public abstract ConversationDao conversationDao();

    public abstract MessageDao messageDao();

    public abstract FileTransferDao fileTransferDao();

    public abstract DiagnosticLogDao diagnosticLogDao();

    public static DnovaDatabase create(Context context) {
        return Room.databaseBuilder(context.getApplicationContext(), DnovaDatabase.class, DB_NAME)
                .build();
    }
}
