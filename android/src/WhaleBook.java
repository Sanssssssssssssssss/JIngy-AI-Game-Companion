package cn.xiaojing.duo;

/** A revisioned notebook shared between the player and the agent. */
final class WhaleBook {
    private final AgentStore prefs;
    WhaleBook(AgentStore prefs){this.prefs=prefs;}
    // A leading space is outside the trimmed title namespace. Keep legacy page
    // keys, and store a revision in the very same preference edit as the text.
    static final class Page {
        final String title,text;
        final long revision;
        private Page(String title,String text,long revision){
            this.title=title;this.text=text;this.revision=revision;
        }
    }
    enum Saved { OK, STALE, INVALID }
    private static final Object LOCK=new Object();
    private static String version(String game){return " rev/"+game;}
    String read(String title){return prefs.getString(title.trim(),"");}
    Page open(String title){
        String game=title.trim();
        synchronized(LOCK){
            return new Page(game,read(game),prefs.getLong(version(game),0));
        }
    }
    Saved save(Page page,String note){
        if(page.title.isEmpty()||page.title.length()>96||note.length()>192
                ||!note.isEmpty()&&PlaySessions.safe(note,192).isEmpty())return Saved.INVALID;
        synchronized(LOCK){
            String rev=version(page.title);
            if(prefs.getLong(rev,0)!=page.revision||!page.text.equals(read(page.title)))return Saved.STALE;
            if(note.equals(page.text))return Saved.OK;
            AgentStore.Editor edit=prefs.edit();
            if(note.isEmpty())edit.remove(page.title);else edit.putString(page.title,note);
            edit.putLong(rev,page.revision+1).apply();
            return Saved.OK;
        }
    }
}
