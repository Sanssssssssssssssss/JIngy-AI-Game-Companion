package cn.xiaojing.duo;

/** Text builds animate the caption clock in WebView and never open audio devices. */
final class Speech {
    private final Companion owner;

    Speech(Companion owner, MainActivity context) { this.owner = owner; }
    void say(int id, String line, String mood) { owner.post(id, () -> owner.send("end", "")); }
    void say(int id, String line, String mood, int level, int cut, String tail) { say(id,line,mood); }
    void say(int id, String line, String mood, int level, int cut, String tail, java.util.function.BooleanSupplier canStart) { say(id,line,mood); }
    void listen(int id, boolean auto, boolean quick) { owner.post(id, () -> owner.send("quiet", "文字版请用键盘输入。")); }
    void preview(int id, int tone) { owner.post(id, () -> owner.send("end", "")); }
    void warm(int tone) {}
    void setVolume(int level) {}
    void setInterruption(boolean chosen) {}
    boolean hasLiveHeadset() { return false; }
    boolean liveChatAllowed() { return false; }
    void setLiveChat(boolean on) {}
    void stopInput() {}
    void listen(int id, boolean auto, boolean quick, Companion.ChatInput input) { listen(id,auto,quick); }
    void hold(boolean held) {}
    void finish() {}
    void stop() {}
    void close() {}
}
