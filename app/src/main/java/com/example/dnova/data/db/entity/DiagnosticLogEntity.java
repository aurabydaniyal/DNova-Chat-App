package com.example.dnova.data.db.entity;

import androidx.annotation.NonNull;
import androidx.room.Entity;
import androidx.room.PrimaryKey;

@Entity(tableName = "diagnostic_logs")
public class DiagnosticLogEntity {

    @PrimaryKey(autoGenerate = true)
    public long id;

    public long timestampMs;

    @NonNull
    public String category = "SYSTEM";

    @NonNull
    public String level = "INFO";

    @NonNull
    public String message = "";
}
