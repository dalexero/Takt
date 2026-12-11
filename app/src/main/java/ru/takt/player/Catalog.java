package ru.takt.player;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import java.util.ArrayList;
import java.util.Locale;
import org.json.*;

final class Catalog {
    final String uri, name;
    final ArrayList<Track> tracks = new ArrayList<>();
    static final class Track {
        final String uri, name;
        Track(String uri, String name) { this.uri = uri; this.name = name; }
    }
    Catalog(String uri, String name) { this.uri = uri; this.name = name; }
    static Catalog read(Context c, String key) {
        Uri tree = Uri.parse(key);
        String id = DocumentsContract.getTreeDocumentId(tree);
        String title = id.substring(Math.max(id.lastIndexOf('/'), id.lastIndexOf(':')) + 1);
        try (Cursor row = c.getContentResolver().query(DocumentsContract.buildDocumentUriUsingTree(tree,id),
                new String[]{Document.COLUMN_DISPLAY_NAME},null,null,null)) {
            if (row != null && row.moveToFirst()) title = row.getString(0);
        }
        Catalog folder = new Catalog(key,title);
        String[] columns = {Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE};
        try (Cursor rows = c.getContentResolver().query(DocumentsContract.buildChildDocumentsUriUsingTree(tree,id),columns,null,null,null)) {
            if (rows == null) throw new IllegalStateException();
            while (rows.moveToNext()) {
                String n = rows.getString(1);
                if (n != null && !Document.MIME_TYPE_DIR.equals(rows.getString(2)) &&
                    n.toLowerCase(Locale.ROOT).matches(".*\\.(mp3|m4a|ogg|wav)$"))
                    folder.tracks.add(new Track(DocumentsContract.buildDocumentUriUsingTree(tree,rows.getString(0)).toString(),n));
            }
        }
        folder.tracks.sort((a,b) -> {int v=a.name.compareToIgnoreCase(b.name); return v==0?a.uri.compareTo(b.uri):v;});
        return folder;
    }
    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("catalogs",0); }
    void savePosition(SharedPreferences prefs, int index, int position) {
        Track t=tracks.get(index);
        prefs.edit().putString("file/"+uri,t.uri).putString("label/"+uri,t.name)
            .putInt("pos/"+uri,position).apply();
    }
    int savedIndex(SharedPreferences prefs) {
        String saved=prefs.getString("file/"+uri,"");
        for(int i=0;i<tracks.size();i++) if(tracks.get(i).uri.equals(saved)) return i;
        return -1;
    }
    int savedPosition(SharedPreferences prefs, int index) {
        return index<0 ? 0 : prefs.getInt("pos/"+uri,0);
    }
    static void remember(Context c,Catalog f) {
        prefs(c).edit().putString("name/"+f.uri,f.name).apply();
    }
    static JSONArray library(Context c) throws JSONException {
        SharedPreferences p=prefs(c);
        ArrayList<String> keys=new ArrayList<>(p.getAll().keySet());
        keys.removeIf(k -> !k.startsWith("name/"));
        keys.sort((a,b)->p.getString(a,"").compareToIgnoreCase(p.getString(b,"")));
        JSONArray out=new JSONArray();
        for(String k:keys) {
            String id=k.substring(5);
            out.put(new JSONObject().put("id",id).put("name",p.getString(k,""))
                .put("track",p.getString("label/"+id,"")).put("pos",p.getInt("pos/"+id,0)));
        }
        return out;
    }
}
