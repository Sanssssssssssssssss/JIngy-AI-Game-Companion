package cn.xiaojing.duo;

import android.app.Activity;
import android.app.ActivityOptions;
import android.content.ActivityNotFoundException;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.view.Display;
import java.text.Normalizer;

/** One user-selected document. The caller retains the URI only until confirmation. */
final class PspLaunch {
    private PspLaunch(){}

    static Intent picker(){
        Uri folder=DocumentsContract.buildDocumentUri("com.android.externalstorage.documents","primary:PSP/ISO");
        return new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*").putExtra(Intent.EXTRA_LOCAL_ONLY,true)
            .putExtra(DocumentsContract.EXTRA_INITIAL_URI,folder);
    }

    private static boolean content(Uri uri){
        return uri!=null&&ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())
            &&uri.getAuthority()!=null&&!uri.getAuthority().isEmpty();
    }

    // Match the game editor's 56-character limit. Truncation could merge two journals.
    static String shortName(String file){
        if(file==null||file.length()>60||!file.matches("(?i)[^\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]+\\.(iso|cso|pbp)"))return "";
        String name=file.substring(0,file.length()-4).trim();
        String check=Normalizer.normalize(name,Normalizer.Form.NFKC);
        if(!check.matches(".*[\\p{L}\\p{N}].*")||check.matches(".*[/\\\\].*")
                ||check.matches("(?i)([a-z]|file|content):.*")||PlaySessions.safe(check,56).isEmpty())return "";
        String title=PlaySessions.safe(name,56);
        return WatchMoment.SERIES.equals(title)||WatchMoment.VIDEO.equals(title)?"":title;
    }

    static String title(Context context,Uri uri){
        if(!content(uri))return "";
        try(Cursor row=context.getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){
            if(row==null||!row.moveToFirst())return "";
            int column=row.getColumnIndex(OpenableColumns.DISPLAY_NAME);
            return column<0?"":shortName(row.getString(column));
        }catch(RuntimeException unavailable){return "";}
    }

    // Called on the UI thread only after the player confirms the same URI checked by title().
    static boolean open(Activity host,Uri uri){
        if(!content(uri))return false;
        for(String pkg:new String[]{"org.ppsspp.ppsspp","org.ppsspp.ppssppgold"}){
            Intent view=new Intent(Intent.ACTION_VIEW).addCategory(Intent.CATEGORY_DEFAULT)
                .setClassName(pkg,"org.ppsspp.ppsspp.PpssppActivity")
                .setDataAndType(uri,"application/octet-stream")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_SINGLE_TOP|Intent.FLAG_GRANT_READ_URI_PERMISSION);
            try{
                ActivityOptions options=ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY);
                host.startActivity(view,options.toBundle());
                return true;
            }catch(ActivityNotFoundException missing){/* Try the other edition. */}
            catch(RuntimeException unavailable){return false;}
        }
        return false;
    }
}
