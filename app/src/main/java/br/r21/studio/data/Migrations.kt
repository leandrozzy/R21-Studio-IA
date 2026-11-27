package br.r21.studio.data

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** 1 -> 2: adiciona as tabelas do Editor Autônomo sem tocar em perfis, jobs e estilos existentes. */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `athlete_refs` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `profileId` INTEGER NOT NULL, `label` TEXT NOT NULL, `torso` BLOB NOT NULL, `legs` BLOB NOT NULL, `thumbPath` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS `music` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `uri` TEXT NOT NULL, `title` TEXT NOT NULL, `durationMs` INTEGER NOT NULL, `bpm` REAL NOT NULL, `bpmConf` REAL NOT NULL, `analysisPath` TEXT NOT NULL, `enabled` INTEGER NOT NULL, `addedAt` INTEGER NOT NULL, `error` TEXT NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS `auto_projects` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `status` TEXT NOT NULL, `stage` TEXT NOT NULL, `progress` REAL NOT NULL, `message` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, `settingsJson` TEXT NOT NULL, `profileId` INTEGER NOT NULL, `report` TEXT NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS `auto_videos` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `projectId` INTEGER NOT NULL, `uri` TEXT NOT NULL, `name` TEXT NOT NULL, `durationUs` INTEGER NOT NULL, `width` INTEGER NOT NULL, `height` INTEGER NOT NULL, `fps` REAL NOT NULL, `sizeBytes` INTEGER NOT NULL, `hasAudio` INTEGER NOT NULL, `status` TEXT NOT NULL, `analysisKey` TEXT NOT NULL, `error` TEXT NOT NULL, `signature` TEXT NOT NULL, `momentCount` INTEGER NOT NULL, `athleteCoverage` REAL NOT NULL, `duplicateOf` INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS `auto_outputs` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `projectId` INTEGER NOT NULL, `kind` TEXT NOT NULL, `title` TEXT NOT NULL, `aspect` TEXT NOT NULL, `durationMs` INTEGER NOT NULL, `planJson` TEXT NOT NULL, `outputUri` TEXT NOT NULL, `status` TEXT NOT NULL, `validationJson` TEXT NOT NULL, `approved` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, `coverUri` TEXT NOT NULL, `width` INTEGER NOT NULL, `height` INTEGER NOT NULL, `sizeBytes` INTEGER NOT NULL, `message` TEXT NOT NULL)")
    }
}
