package cn.xiaojing.duo;

import java.io.IOException;
import java.io.InputStream;

/** Process resources used by the conversation worker. */
interface AgentHost extends AgentStore.Source {
    long elapsedRealtime();
    InputStream asset(String name) throws IOException;
    Provider provider() throws IOException;
    // Changing or clearing the connection invalidates work started with the old one.
    long revision();
}
