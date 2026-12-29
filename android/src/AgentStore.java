package cn.xiaojing.duo;

import java.io.File;

/** A named store. Apply an edit as a single change visible to all readers. */
interface AgentStore {
    interface Source {
        AgentStore store(String name);
        File files();
    }
    String getString(String key,String fallback);
    long getLong(String key,long fallback);
    Editor edit();
    interface Editor {
        Editor putString(String key,String value);
        Editor putLong(String key,long value);
        Editor remove(String key);
        void apply();
    }
}
