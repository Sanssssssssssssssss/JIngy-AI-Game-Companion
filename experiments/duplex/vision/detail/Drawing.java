package cn.xiaojing.duo;

/** One synthetic frame. Keep scene coordinates identical on Java2D and Android. */
interface Drawing {
    int W=1920, H=1080;
    enum Face { DEFAULT, MONOSPACE, BOLD }
    void background(int argb);
    void color(int argb);
    void alpha(int value);
    void font(int size,Face face);
    void center();
    void rect(float x,float y,float right,float bottom);
    void circle(float x,float y,float radius);
    void text(String text,float x,float y);
}
