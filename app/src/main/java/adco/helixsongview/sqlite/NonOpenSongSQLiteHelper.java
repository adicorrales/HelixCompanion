package adco.helixsongview.sqlite;

import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.net.Uri;
import android.util.Log;

import adco.helixsongview.R;
import adco.helixsongview.interfaces.MainActivityInterface;
import adco.helixsongview.songprocessing.DrumCalculations;
import adco.helixsongview.songprocessing.Song;


import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;

public class NonOpenSongSQLiteHelper extends SQLiteOpenHelper {

    private Uri appDB, userDB; // appDB is app hidden (but useable), userDB is one in OpenSong/Settings
    private File appDBFile;
    public static final String TAG = "NonOSSQLHelper";
    private final MainActivityInterface mainActivityInterface;
    private final Context c;
    private boolean initialiseUserDB = false;

    // Database Version
    private static final int DATABASE_VERSION = 11;

    private static String getDatabasePath(Context c) {
        MainActivityInterface mai = (MainActivityInterface) c;
        File dbFile = mai.getStorageAccess().getAppSpecificFile("Database", "", SQLite.NON_OS_DATABASE_NAME);
        return dbFile.getAbsolutePath();
    }

    // Name of this device's copy of the database inside the synchronised Settings folder
    private String getUserDBFilename() {
        return mainActivityInterface.getStorageAccess()
                .deviceSpecificFilename(SQLite.NON_OS_DATABASE_NAME);
    }

    public NonOpenSongSQLiteHelper(Context c) {
        super(c, getDatabasePath(c), null, DATABASE_VERSION);
        this.mainActivityInterface = (MainActivityInterface) c;
        this.c = c;

        // Get a reference to the database files/uris (app and user)
        getDatabaseUris();

        // Ensure the database is imported/synced from user storage before use
        // Check for a previous version in user storage
        // If it exists and isn't empty, copy it in to the appDB
        // If it doesn't exist, or is empty copy our appDB to the userDB
        importDatabase();
    }

    private void getDatabaseUris() {
        appDBFile = mainActivityInterface.getStorageAccess().getAppSpecificFile("Database","",SQLite.NON_OS_DATABASE_NAME);

        appDB = Uri.fromFile(appDBFile);
        // The copy kept in the synchronised Settings folder is per device so two devices
        // never write to the same database file (and create sync conflict copies)
        userDB = mainActivityInterface.getStorageAccess().getUriForItem(
                "Settings", "", getUserDBFilename());

        // If the userDB uri doesn't exist, copy the appDB now it is ready
        try {
            if (!mainActivityInterface.getStorageAccess().uriExists(userDB)) {
                initialiseUserDB = true;
                copyUserDatabase();
            }
        } catch (Exception e) {
            Log.d(TAG,"userDB doesn't exist");
        }
    }

    private void importDatabase() {
        // This copies in the version in the settings folder if it exists and isn't empty
        boolean copied;
        if (appDB==null || userDB==null || appDBFile==null) {
            getDatabaseUris();
        }

        if (mainActivityInterface.getStorageAccess().uriTreeValid(userDB) && mainActivityInterface.getStorageAccess().uriExists(userDB) &&
                mainActivityInterface.getStorageAccess().getFileSizeFromUri(userDB)>0) {
            InputStream inputStream = mainActivityInterface.getStorageAccess().getInputStream(userDB);
            OutputStream outputStream = mainActivityInterface.getStorageAccess().getOutputStream(appDB);
            copied = mainActivityInterface.getStorageAccess().copyFile(inputStream,outputStream);
            mainActivityInterface.getStorageAccess().updateFileActivityLog(TAG+" importDatabase copyFile from "+userDB+" to "+appDB+": "+copied);
        } else if (mainActivityInterface.getStorageAccess().uriTreeValid(userDB)){
            mainActivityInterface.getStorageAccess().updateFileActivityLog(TAG+" importDatabse Create Settings/"+getUserDBFilename()+" deleteOld=false");
            mainActivityInterface.getStorageAccess().lollipopCreateFileForOutputStream(false, userDB,null,"Settings","",
                    getUserDBFilename());
            copied = copyUserDatabase();
            mainActivityInterface.getStorageAccess().updateFileActivityLog(TAG+": Create new "+getUserDBFilename()+" at OpenSong/Settings/ and copy to appCache - success: "+copied);
        }

        // Check we have the columns we need (match to the latest version)!

        // After the file is copied into appDBFile, we simply open it.
        // getWritableDatabase() will automatically compare the version of the file
        // you just copied with DATABASE_VERSION.
        // If they differ, it triggers onUpgrade() automatically.
        try {
            Log.d(TAG, "Database imported and verified version: " + getWritableDatabase().getVersion());
        } catch (Exception e) {
            Log.e(TAG, "Error verifying imported database", e);
        }
    }

    /*public void importDB(String dbToImport, boolean overwrite) {
        // 1. Force external file upgrade (this is fine as a standalone, short-lived helper)
        SQLiteOpenHelper tempHelper = new SQLiteOpenHelper(c, dbToImport, null, DATABASE_VERSION) {
            @Override public void onCreate(SQLiteDatabase db) {}
            @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
                NonOpenSongSQLiteHelper.applySurgicalUpgrade(db, oldVersion);
            }
        };
        tempHelper.getWritableDatabase().close(); // Safe to close here because it's a specific, temp helper
        tempHelper.close();

        // 2. Perform the merge using the application's persistent database reference
        // Defensive check
        SQLiteDatabase currentDB = getWritableDatabase();
        if (currentDB == null) {
            Log.e(TAG, "Could not get writable database for import");
            return;
        }

        try {
            currentDB.execSQL("ATTACH DATABASE '" + dbToImport + "' AS tempDb");

            try {
                currentDB.beginTransaction();

                String sql = (overwrite)
                        ? "REPLACE INTO main." + SQLite.TABLE_NAME + " SELECT * FROM tempDb." + SQLite.TABLE_NAME
                        : "INSERT OR IGNORE INTO main." + SQLite.TABLE_NAME + " SELECT * FROM tempDb." + SQLite.TABLE_NAME;

                currentDB.execSQL(sql);
                currentDB.setTransactionSuccessful();
            } finally {
                currentDB.endTransaction();
            }

        } catch (OutOfMemoryError | Exception e) {
            Log.e(TAG, "Database import failed", e);
        } finally {
            try {
                currentDB.execSQL("DETACH DATABASE tempDb");
            } catch (Exception e) {
                Log.e(TAG, "Failed to detach tempDb", e);
            }
        }
    }*/
    public void importDB(String dbToImport, boolean overwrite) {
        // 1. Force external file upgrade
        SQLiteOpenHelper tempHelper = new SQLiteOpenHelper(c, dbToImport, null, DATABASE_VERSION) {
            @Override public void onCreate(SQLiteDatabase db) {}
            @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
                NonOpenSongSQLiteHelper.applySurgicalUpgrade(db, oldVersion);
            }
        };
        tempHelper.getWritableDatabase().close();
        tempHelper.close();

        // 2. Perform the merge using the application's persistent database reference
        SQLiteDatabase currentDB = getWritableDatabase();
        if (currentDB == null) {
            Log.e(TAG, "Could not get writable database for import");
            return;
        }

        try {
            currentDB.execSQL("ATTACH DATABASE '" + dbToImport + "' AS tempDb");

            try {
                currentDB.beginTransaction();

                // Explicitly list all columns except COLUMN_ID
                String[] columns = {
                        SQLite.COLUMN_SONGID, SQLite.COLUMN_FILENAME, SQLite.COLUMN_FOLDER,
                        SQLite.COLUMN_TITLE, SQLite.COLUMN_AUTHOR, SQLite.COLUMN_COPYRIGHT,
                        SQLite.COLUMN_LYRICS, SQLite.COLUMN_HYMNNUM, SQLite.COLUMN_CCLI,
                        SQLite.COLUMN_THEME, SQLite.COLUMN_ALTTHEME, SQLite.COLUMN_USER1,
                        SQLite.COLUMN_USER2, SQLite.COLUMN_USER3, SQLite.COLUMN_BEATBUDDY_SONG,
                        SQLite.COLUMN_BEATBUDDY_KIT, SQLite.COLUMN_DRUMMER, SQLite.COLUMN_DRUMMER_KIT,
                        SQLite.COLUMN_KEY, SQLite.COLUMN_KEY_ORIGINAL, SQLite.COLUMN_PREFERRED_INSTRUMENT,
                        SQLite.COLUMN_PREVIEWOVERRIDE, SQLite.COLUMN_TIMESIG, SQLite.COLUMN_AKA,
                        SQLite.COLUMN_AUTOSCROLL_DELAY, SQLite.COLUMN_AUTOSCROLL_LENGTH,
                        SQLite.COLUMN_TEMPO, SQLite.COLUMN_PAD_FILE, SQLite.COLUMN_PAD_LOOP,
                        SQLite.COLUMN_MIDI, SQLite.COLUMN_MIDI_INDEX, SQLite.COLUMN_CAPO,
                        SQLite.COLUMN_CAPO_PRINT, SQLite.COLUMN_CUSTOM_CHORDS, SQLite.COLUMN_NOTES,
                        SQLite.COLUMN_ABC, SQLite.COLUMN_ABC_TRANSPOSE, SQLite.COLUMN_LINK_YOUTUBE,
                        SQLite.COLUMN_LINK_WEB, SQLite.COLUMN_LINK_AUDIO, SQLite.COLUMN_LINK_OTHER,
                        SQLite.COLUMN_PRESENTATIONORDER, SQLite.COLUMN_FILETYPE, SQLite.COLUMN_UUID,
                        SQLite.COLUMN_LAST_MODIFIED
                };

                String columnListString = android.text.TextUtils.join(", ", columns);

                // Step 1: Insert any new records that don't exist yet (ignores existing ones)
                String insertSql = "INSERT OR IGNORE INTO main." + SQLite.TABLE_NAME + " (" + columnListString + ") " +
                        "SELECT " + columnListString + " FROM tempDb." + SQLite.TABLE_NAME;
                currentDB.execSQL(insertSql);

                // Step 2: If overwrite is true, update existing matching records by songid
                if (overwrite) {
                    StringBuilder updateSet = new StringBuilder();
                    for (int i = 0; i < columns.length; i++) {
                        String col = columns[i];
                        if (!col.equals(SQLite.COLUMN_SONGID)) {
                            updateSet.append(col).append(" = (SELECT ").append(col)
                                    .append(" FROM tempDb.").append(SQLite.TABLE_NAME)
                                    .append(" WHERE tempDb.").append(SQLite.TABLE_NAME).append(".").append(SQLite.COLUMN_SONGID)
                                    .append(" = main.").append(SQLite.TABLE_NAME).append(".").append(SQLite.COLUMN_SONGID)
                                    .append(")"); // <-- Fixed: Use .append(")") here

                            if (i < columns.length - 1) {
                                updateSet.append(", ");
                            }
                        }
                    }

                    String updateSql = "UPDATE main." + SQLite.TABLE_NAME + " SET " + updateSet.toString() +
                            " WHERE " + SQLite.COLUMN_SONGID + " IN (SELECT " + SQLite.COLUMN_SONGID + " FROM tempDb." + SQLite.TABLE_NAME + ")";
                    currentDB.execSQL(updateSql);
                }

                currentDB.setTransactionSuccessful();
            } finally {
                currentDB.endTransaction();
            }

        } catch (OutOfMemoryError | Exception e) {
            Log.e(TAG, "Database import failed", e);
        } finally {
            try {
                currentDB.execSQL("DETACH DATABASE tempDb");
            } catch (Exception e) {
                Log.e(TAG, "Failed to detach tempDb", e);
            }

            // --- REFRESH ROUTINE ---
            // 1. Close the SQLiteOpenHelper so it drops its cached connection state
            close();

            // 2. Sync the updated internal app database back to the user's OpenSong/Settings folder
            copyUserDatabase();

            if (mainActivityInterface!=null) {
            mainActivityInterface.getThreadPoolExecutor().execute(() -> {
                // 3. Trigger a full song index rebuild and refresh the UI menus
                if (mainActivityInterface != null && mainActivityInterface.getSongListBuildIndex() != null) {
                    mainActivityInterface.getSongListBuildIndex().setIndexRequired(true);
                    mainActivityInterface.getSongListBuildIndex().setFullIndexRequired(true);
                }
                if (mainActivityInterface != null) {
                    mainActivityInterface.updateSongMenu(null, null, null);
                }
            });
            }
        }
    }

    public boolean copyUserDatabase() {
        // This copies the app persistent database (app cache) into the user's OpenSong/Settings folder
        // GE It should only need done at app close, since it is never used directly

        // In case there was an issue and the Uris are null, get them again
        if ((appDB==null || userDB==null) && !initialiseUserDB) {
            getDatabaseUris();
        }

        if (mainActivityInterface.getStorageAccess().uriTreeValid(userDB) ||
                !mainActivityInterface.getStorageAccess().uriExists(userDB)) {

            // Get an input stream for the app database so we can copy it
            InputStream inputStream = mainActivityInterface.getStorageAccess().getInputStream(appDB);

            // Make sure the userDB file exists if it isn't there - may not have been used before
            if (!mainActivityInterface.getStorageAccess().uriExists(userDB)) {
                mainActivityInterface.getStorageAccess().makeSureFileIsRegistered("Settings","",getUserDBFilename(),false);
            }

            // Get an output stream for the userDB to copy into
            OutputStream outputStream = mainActivityInterface.getStorageAccess().getOutputStream(userDB);

            // If all is well, attempt the copy
            boolean copied;
            if (inputStream != null && outputStream != null) {
                mainActivityInterface.getStorageAccess().updateFileActivityLog(TAG + " copyNonOpenSongAppDB copyFile from " + appDB + " to " + userDB);
                copied = mainActivityInterface.getStorageAccess().copyFile(inputStream, outputStream);
                Log.d(TAG, "Copy user database " + SQLite.NON_OS_DATABASE_NAME + " from " + appDB + " to " + userDB + " - success:" + copied);
            } else {
                copied = false;
            }
            return copied;
        }
        return false;
    }

    @Override
    public void onCreate(SQLiteDatabase db2) {
        db2.execSQL(SQLite.CREATE_TABLE);
    }

    public void initialise() {
        try {
            // Just calling this triggers the SQLiteOpenHelper lifecycle.
            // Do NOT use 'try (...)', because that calls close() automatically.
            getWritableDatabase();
            Log.d(TAG, "Database initialized successfully.");
        } catch (OutOfMemoryError | Exception e) { // Keep both here
            // Keep the catch block for hardware/IO errors.
            Log.e(TAG, "Database initialization failed", e);
        }
    }


    public static void applySurgicalUpgrade(SQLiteDatabase db, int oldVersion) {
        if (oldVersion < 4) addColumnIfMissing(db, SQLite.COLUMN_KEY_ORIGINAL, "TEXT");
        if (oldVersion < 6) {
            addColumnIfMissing(db, SQLite.COLUMN_BEATBUDDY_SONG, "TEXT");
            addColumnIfMissing(db, SQLite.COLUMN_BEATBUDDY_KIT, "TEXT");
            addColumnIfMissing(db, SQLite.COLUMN_ABC_TRANSPOSE, "TEXT");
            addColumnIfMissing(db, SQLite.COLUMN_PREFERRED_INSTRUMENT, "TEXT");
        }
        if (oldVersion < 7) addColumnIfMissing(db, SQLite.COLUMN_UUID, "TEXT");
        if (oldVersion < 8) addColumnIfMissing(db, SQLite.COLUMN_LAST_MODIFIED, "TEXT");
        if (oldVersion < 9) addColumnIfMissing(db, SQLite.COLUMN_PREVIEWOVERRIDE, "TEXT");
        if (oldVersion < 11) {
            addColumnIfMissing(db, SQLite.COLUMN_DRUMMER, "TEXT");
            addColumnIfMissing(db, SQLite.COLUMN_DRUMMER_KIT, "TEXT");
        }
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        Log.d(TAG, "Upgrading from " + oldVersion + " to " + newVersion);
        applySurgicalUpgrade(db, oldVersion);
    }

    public static void addColumnIfMissing(SQLiteDatabase db, String columnName, String columnType) {
        // PRAGMA table_info returns one row for each column in the table
        try (Cursor cursor = db.rawQuery("PRAGMA table_info(" + SQLite.TABLE_NAME + ")", null)) {
            boolean columnExists = false;
            int nameIndex = cursor.getColumnIndex("name");

            while (cursor.moveToNext()) {
                if (nameIndex != -1 && columnName.equals(cursor.getString(nameIndex))) {
                    columnExists = true;
                    break;
                }
            }

            if (!columnExists) {
                db.execSQL("ALTER TABLE " + SQLite.TABLE_NAME + " ADD COLUMN " + columnName + " " + columnType);
            }
        } catch (OutOfMemoryError | Exception e) { // Keep both here
            Log.e(TAG, "Error checking/adding column: " + columnName, e);
        }
    }

    // Create, delete and update entries
    public void createSong(String folder, String filename) {
        // Creates a basic song entry to the database
        try {
            // Retrieve the persistent instance instead of a resource to be closed
            SQLiteDatabase db = getWritableDatabase();
            mainActivityInterface.getCommonSQL().createSong(db, folder, filename);
        } catch (OutOfMemoryError | Exception e) { // Keep both here
            // Keep the catch block for hardware/IO errors
            Log.e(TAG, "Error creating song", e);
        }
    }

    public boolean deleteSong(String folder, String filename) {
        try {
            // Retrieve the database instance without closing it
            SQLiteDatabase db = getWritableDatabase();
            int rowsAffected = mainActivityInterface.getCommonSQL().deleteSong(db, folder, filename);
            return rowsAffected > 0; // Standard check: > 0 means a row was actually deleted
        } catch (OutOfMemoryError | Exception e) { // Keep both here
            Log.e(TAG, "Error deleting song", e);
            return false;
        }
    }

    public void updateSong(Song thisSong) {
        try {
            // Retrieve the persistent instance managed by SQLiteOpenHelper
            SQLiteDatabase db = getWritableDatabase();
            mainActivityInterface.getCommonSQL().updateSong(db, thisSong);
        } catch (OutOfMemoryError | Exception e) { // Keep both here
            // Catching Exception is sufficient; OutOfMemoryError is likely
            // a symptom of a deeper issue elsewhere in the app.
            Log.e(TAG, "Error updating song", e);
        }
    }
    public boolean renameSong(String oldFolder, String newFolder, String oldName, String newName) {
        try {
            // Retrieve the persistent instance managed by SQLiteOpenHelper
            SQLiteDatabase db = getWritableDatabase();
            return mainActivityInterface.getCommonSQL().renameSong(db, oldFolder, newFolder, oldName, newName);
        } catch (OutOfMemoryError | Exception e) { // Keep both here
            Log.e(TAG, "Error renaming song", e);
            return false;
        }
    }

    // Get song information
    public String getKey(String folder, String filename) {
        try {
            // Retrieve the persistent instance managed by SQLiteOpenHelper
            SQLiteDatabase db = getReadableDatabase();
            return mainActivityInterface.getCommonSQL().getKey(db, folder, filename);
        } catch (OutOfMemoryError | Exception e) { // Keep both here
            // Logging the error is sufficient.
            Log.e(TAG, "Error getting key", e);
            return "";
        }
    }
    public String getCapo(String folder, String filename) {
        try {
            // Retrieve the persistent instance managed by SQLiteOpenHelper
            SQLiteDatabase db = getReadableDatabase();
            return mainActivityInterface.getCommonSQL().getCapo(db, folder, filename);
        } catch (OutOfMemoryError | Exception e) { // Keep both here
            // Logging the error is sufficient.
            Log.e(TAG, "Error getting capo", e);
            return "";
        }
    }
    public boolean songExists(String folder, String filename) {
        try {
            // Retrieve the persistent instance managed by SQLiteOpenHelper
            SQLiteDatabase db = getReadableDatabase();
            return mainActivityInterface.getCommonSQL().songExists(db, folder, filename);
        } catch (OutOfMemoryError | Exception e) { // Keep both here
            Log.e(TAG, "Error checking if song exists", e);
            return false;
        }
    }

    // Find specific song
    public Song getSpecificSong(String folder, String filename) {
        Song thisSong = new Song();
        String songId = mainActivityInterface.getCommonSQL().getAnySongId(folder, filename);

        // Retrieve references without using try-with-resources
        SQLiteDatabase db = mainActivityInterface.getSQLiteHelper().getWritableDatabase();
        SQLiteDatabase db2 = getReadableDatabase();

        try {
            // Get the basics from the main DB
            thisSong = mainActivityInterface.getCommonSQL().getSpecificSong(db, folder, filename);

            // Check for extra info in the NonOpenSongDatabase
            if (mainActivityInterface.getCommonSQL().songExists(db2, folder, filename)) {
                // Get detailed values
                thisSong = mainActivityInterface.getCommonSQL().getSpecificSong(db2, folder, filename);

                // Update values in the temporary main database
                mainActivityInterface.getCommonSQL().updateSong(db, thisSong);
            }
        } catch (OutOfMemoryError | Exception e) { // Keep both here
            Log.e(TAG, "Error fetching specific song", e);
            thisSong.setFolder(folder);
            thisSong.setFilename(filename);
            thisSong.setSongid(songId);
        }
        return thisSong;
    }


    // Datagbase actions
    public void exportDatabase() {
        // Export a CSV version of the persistent database
        try {
            // Retrieve the persistent instance managed by SQLiteOpenHelper
            SQLiteDatabase db = getReadableDatabase();
            mainActivityInterface.getCommonSQL().exportDatabase(db, "NonOpenSongSongs.csv");
        } catch (OutOfMemoryError | Exception e) { // Keep both here
            Log.e(TAG, "Error exporting database to CSV", e);
        }
    }
    public void backupPersistentDatabase() {
        // This copies the appDB file to a backup file
        if (appDB==null) {
            getDatabaseUris();
        }
        // Get the date to append to the backup file
        String date = new SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(new Date());
        String backupFileName = mainActivityInterface.getStorageAccess().deviceSpecificFilename(
                SQLite.NON_OS_DATABASE_NAME.replace(".db","_backup_"+date+".db"));
        Uri backupUri = mainActivityInterface.getStorageAccess().getUriForItem("Backups","",backupFileName);
        mainActivityInterface.getStorageAccess().lollipopCreateFileForOutputStream(true,backupUri,null,"Backups","",backupFileName);
        InputStream inputStream = mainActivityInterface.getStorageAccess().getInputStream(appDB);
        OutputStream outputStream = mainActivityInterface.getStorageAccess().getOutputStream(backupUri);
        if (inputStream!=null && outputStream!=null) {
            if (mainActivityInterface.getStorageAccess().copyFile(inputStream, outputStream)) {
                c.startActivity(Intent.createChooser(mainActivityInterface.getExportActions().setShareIntent(backupFileName, "application/vnd.sqlite3", backupUri, null), backupFileName));
            } else {
                mainActivityInterface.getShowToast().doIt(c.getString(R.string.error));
            }
        } else {
            mainActivityInterface.getShowToast().doIt(c.getString(R.string.error));
        }
    }
    public void importDatabaseBackup() {
        String returnlog;
        String temp_backup_filename = mainActivityInterface.getStorageAccess()
                .deviceSpecificFilename("persistent_temp_backup.db");
        // The app has already copied the appDB to the userDB before this step - our backup plan in case of issue!
        // Copy this file into the Settings folder
        InputStream inputStream = mainActivityInterface.getStorageAccess().getInputStream(appDB);
        Uri tempFileUri = mainActivityInterface.getStorageAccess().getUriForItem("Backups","",temp_backup_filename);
        mainActivityInterface.getStorageAccess().lollipopCreateFileForOutputStream(true,tempFileUri,null,"Backups","",temp_backup_filename);
        OutputStream outputStream = mainActivityInterface.getStorageAccess().getOutputStream(tempFileUri);

        // Only proceed if this step works
        if (mainActivityInterface.getStorageAccess().copyFile(inputStream,outputStream)) {
            // Now we have some confidence that we can continue as we have a backup
            // Overwrite the userDB with the imported uri
            inputStream = mainActivityInterface.getStorageAccess().getInputStream(mainActivityInterface.getImportUri());
            outputStream = mainActivityInterface.getStorageAccess().getOutputStream(userDB);

            // Only proceed if this step works
            if (mainActivityInterface.getStorageAccess().copyFile(inputStream,outputStream)) {
                // Now we overwrite the appDB file
                inputStream = mainActivityInterface.getStorageAccess().getInputStream(mainActivityInterface.getImportUri());
                outputStream = mainActivityInterface.getStorageAccess().getOutputStream(appDB);

                // Only proceed if this step works
                if (mainActivityInterface.getStorageAccess().copyFile(inputStream,outputStream)) {
                    // It has worked, so now we can delete the temporary file
                    mainActivityInterface.getStorageAccess().deleteFile(tempFileUri);
                    // Now rebuild the song index
                    mainActivityInterface.getSongListBuildIndex().setIndexRequired(true);
                    mainActivityInterface.getSongListBuildIndex().setFullIndexRequired(true);
                    mainActivityInterface.updateSongMenu(null,null,null);
                    returnlog = "success";

                } else {
                    returnlog = "overwriteappDBerror";
                }
            } else {
                returnlog = "overwriteuserDBerror";
            }
        } else {
            returnlog = "backuperror";
        }
        if (returnlog.equals("success")) {
            mainActivityInterface.getShowToast().success();
        } else {
            mainActivityInterface.getShowToast().error();
        }
    }


}
