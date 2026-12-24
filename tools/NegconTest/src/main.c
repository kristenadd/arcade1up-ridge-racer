/*
 * neGcon Test for the PlayStation: every neGcon button, the twist in percent with 0 in the
 * middle, and the analog I, II and L buttons in percent, live. The PlayStation counterpart of
 * the cabinet's Wheel and Pedal Test: it shows the values a game reads from controller port 1.
 *
 * Bare metal: no SDK and no BIOS calls, only the GPU, controller port and interrupt registers.
 */
typedef unsigned char u8;
typedef unsigned short u16;
typedef unsigned int u32;

#include "font.h"   /* built by mkfont.py: font_tex, FONT_* */

#define R32(a) (*(volatile u32 *)(a))
#define R16(a) (*(volatile u16 *)(a))
#define R8(a)  (*(volatile u8 *)(a))
#define I_STAT    R32(0x1F801070)
#define I_MASK    R32(0x1F801074)
#define GP0       R32(0x1F801810)
#define GP1       R32(0x1F801814)
#define JOY_DATA  R8(0x1F801040)
#define JOY_STAT  R32(0x1F801044)
#define JOY_MODE  R16(0x1F801048)
#define JOY_CTRL  R16(0x1F80104A)
#define JOY_BAUD  R16(0x1F80104E)

/* The Wheel and Pedal Test's colours, 0xRRGGBB. */
#define BG     0x070B18
#define BOX    0x182444
#define LINE   0x2C3A60
#define ACCENT 0x35D2FF
#define HILITE 0xFFB627
#define TEXT   0xF2F5FF
#define DIM    0x8A93B5
#define WARN   0xFF5A4E
#define GOOD   0x4ADE80
#define RED    0xFF6B5E
#define SHELL  0x4A5674
#define HOLE   0x111A33

/* ---------------------------------------------------------------- start */

extern u32 __bss_start[], __bss_end[];
int main(void);

__attribute__((naked, noreturn, section(".text.start"))) void _start(void) {
    __asm__ volatile(
        ".set noreorder\n"
        "mtc0 $zero, $12\n"            /* interrupts off: everything here is polled */
        "nop\n"
        "lui $sp, 0x801f\n"
        "ori $sp, $sp, 0xff00\n"
        "j main\n"
        "nop\n");
}

/* The compiler may call these for copies and clears. */
void *memcpy(void *d, const void *s, unsigned n) {
    volatile u8 *p = d;
    const u8 *q = s;
    while (n--) *p++ = *q++;
    return d;
}

void *memset(void *d, int c, unsigned n) {
    volatile u8 *p = d;
    while (n--) *p++ = c;
    return d;
}

/* ---------------------------------------------------------------- GPU */

static void gp_ready(void) { while (!(GP1 & 1u << 26)) {} }
static u32 bgr(u32 c) { return (c & 0xFF) << 16 | (c & 0xFF00) | c >> 16; }
static u32 xy(int x, int y) { return (u32)(y & 0xFFFF) << 16 | (x & 0xFFFF); }

static void rect(int x, int y, int w, int h, u32 col) {
    if (w <= 0 || h <= 0) return;
    gp_ready();
    GP0 = 0x60000000 | bgr(col); GP0 = xy(x, y); GP0 = xy(w, h);
}

/* A filled circle, one line at a time. */
static void disc(int cx, int cy, int r, u32 col) {
    int x = r;
    for (int y = 0; y <= r; y++) {
        while (x * x + y * y > r * r + r) x--;
        rect(cx - x, cy + y, 2 * x + 1, 1, col);
        if (y) rect(cx - x, cy - y, 2 * x + 1, 1, col);
    }
}

/* A filled box with rounded corners. */
static void box(int x, int y, int w, int h, int r, u32 col) {
    int k = r;
    for (int i = 0; i < r; i++) {      /* i = lines from the middle of the corner outwards */
        while (k * k + (i + 1) * (i + 1) > r * r + r) k--;
        rect(x + r - k, y + r - 1 - i, w - 2 * (r - k), 1, col);
        rect(x + r - k, y + h - r + i, w - 2 * (r - k), 1, col);
    }
    rect(x, y + r, w, h - 2 * r, col);
}

/* Font sizes: 0 = 5x7, 1 = 10x14, 2 = 20x28 (digits, + - and % only). */
static int text_w(const char *s, int size) {
    int n = 0;
    while (*s++) n++;
    return n ? (n * 6 - 1) << size : 0;
}

static void text(const char *s, int x, int y, int size, u32 col) {
    int cell = 8 << size, per_row = 256 / cell;
    for (; *s; s++, x += 6 << size) {
        const char *set = size == 2 ? FONT_BIG : FONT_SET;
        int i = 0;
        while (set[i] && set[i] != *s) i++;
        if (!set[i]) continue;                                    /* a space */
        int u = i % per_row * cell, v = FONT_V(size) + i / per_row * cell;
        gp_ready();
        GP0 = 0x64000000 | bgr(col);                              /* tinted by col */
        GP0 = xy(x, y);
        GP0 = (u32)((256 << 6) | (640 >> 4)) << 16 | v << 8 | u;   /* palette at 640,256 */
        GP0 = xy(cell, cell);
    }
}

static void text_c(const char *s, int cx, int y, int size, u32 col) {
    text(s, cx - text_w(s, size) / 2, y, size, col);
}

static void text_r(const char *s, int x, int y, int size, u32 col) {
    text(s, x - text_w(s, size), y, size, col);
}

static void upload(int x, int y, int w, int h, const u32 *d) {
    gp_ready();
    GP0 = 0x01000000;
    GP0 = 0xA0000000; GP0 = xy(x, y); GP0 = xy(w, h);
    for (int n = w * h / 2; n > 0; n--) GP0 = *d++;
}

static void gpu_init(void) {
    static const u32 clut[8] = {0x42100000};    /* 0 = clear, 1 = half white, so the tint is exact */
    GP1 = 0x00000000;                           /* reset */
    GP1 = 0x08000001;                           /* 320x240, NTSC, 15-bit */
    GP1 = 0x06C60260;
    GP1 = 0x07040010;
    upload(640, 0, 64, FONT_H, font_tex);
    upload(640, 256, 16, 1, clut);
    GP0 = 0xE1000400 | 640 / 64;                /* 4-bit texture page at 640,0 */
    GP0 = 0xE2000000;
    GP0 = 0xE6000000;
}

static int buf;

static void frame_begin(void) {
    int y = buf ? 256 : 0;
    gp_ready();
    GP0 = 0xE3000000 | y << 10;
    GP0 = 0xE4000000 | (y + 239) << 10 | 319;
    GP0 = 0xE5000000 | y << 11;
    rect(0, 0, 320, 240, BG);
}

static void frame_end(void) {
    gp_ready();
    I_STAT = ~1u;
    while (!(I_STAT & 1)) {}
    GP1 = 0x05000000 | (buf ? 256 : 0) << 10;
    GP1 = 0x03000000;                           /* display on */
    buf ^= 1;
}

/* ---------------------------------------------------------------- controller port 1 */

static u8 pad[8];       /* id, 0x5A, buttons (2), twist, I, II, L */
static int pad_len;     /* bytes read; 0 = nothing plugged in */

static void spin(int n) { while (n--) __asm__ volatile("nop"); }

/* Swap one byte. Returns -1 if the port doesn't answer. */
static int swap(int out, int *ack) {
    int t;
    for (t = 20000; !(JOY_STAT & 1); ) if (!--t) return -1;
    I_STAT = ~0x80u;
    JOY_DATA = out;
    for (t = 20000; !(JOY_STAT & 2); ) if (!--t) return -1;
    int in = JOY_DATA;
    *ack = 0;
    for (t = 400; t; t--) if (I_STAT & 0x80) { *ack = 1; break; }
    if (*ack) {
        for (t = 2000; t && (JOY_STAT & 0x80); t--) {}   /* wait for /ACK to end */
        JOY_CTRL |= 0x10;
        I_STAT = ~0x80u;
    }
    return in;
}

static void pad_read(void) {
    u8 b[8];
    int ack = 0, n = 0, want = 8;
    JOY_CTRL = 0x40;
    JOY_BAUD = 0x88;
    JOY_MODE = 0x0D;
    JOY_CTRL = 0x1003;                          /* select port 1, /ACK interrupt on */
    spin(600);
    if (swap(0x01, &ack) >= 0 && ack) {
        while (n < want) {
            int v = swap(n == 0 ? 0x42 : 0, &ack);
            if (v < 0) break;
            b[n++] = v;
            if (n == 1) { want = 2 + 2 * (v & 15 ? v & 15 : 16); if (want > 8) want = 8; }
            if (!ack) break;
        }
    }
    JOY_CTRL = 0;
    pad_len = n >= 4 && n == want && b[1] == 0x5A ? n : 0;
    for (int i = 0; i < 8; i++) pad[i] = i < pad_len ? b[i] : 0;
}

/* ---------------------------------------------------------------- the screen */

/* neGcon bits in the button word, 0 = pressed */
enum { START = 3, UP = 4, RIGHT = 5, DOWN = 6, LEFT = 7, R = 11, B = 12, A = 13 };

/* Whole percent, rounded; full travel is exactly 100. */
static int percent(int v, int full) { return (v * 200 + full) / (2 * full); }

static char *put_num(char *s, int n) {
    if (n >= 100) *s++ = '0' + n / 100;
    if (n >= 10) *s++ = '0' + n / 10 % 10;
    *s++ = '0' + n % 10;
    *s = 0;
    return s;
}

static u32 mix(u32 a, u32 b, int t) {           /* t = 0..255 */
    u32 out = 0;
    t += t >> 7;                                /* 0..256: a shift, not a divide right after the multiply */
    for (int s = 0; s < 24; s += 8) {
        int x = a >> s & 255, y = b >> s & 255;
        out |= (u32)(x + ((y - x) * t >> 8)) << s;
    }
    return out;
}

static void round_button(const char *name, int x, int y, int level, u32 lit) {
    disc(x, y, 12, HOLE);
    disc(x, y, 10, mix(LINE, lit, level));
    text_c(name, x + 1, y - 3, 0, level > 100 ? BG : TEXT);
}

static void controller(u32 down, int i, int ii, int l) {
#define ON(b) (down >> (b) & 1)
    /* shoulders: L is analog and fills up, R is on/off */
    box(40, 32, 72, 18, 5, LINE);
    if (l) box(40, 32, 10 + 62 * l / 255, 18, 5, HILITE);
    text_c("L", 76, 35, 0, l > 128 ? BG : TEXT);
    box(208, 32, 72, 18, 5, ON(R) ? HILITE : LINE);
    text_c("R", 244, 35, 0, ON(R) ? BG : TEXT);
    /* the two halves and the joint they twist on */
    box(136, 62, 48, 38, 4, LINE);
    box(24, 45, 116, 74, 16, SHELL);
    box(180, 45, 116, 74, 16, SHELL);
    /* D-pad */
    int cx = 76, cy = 82;
    box(cx - 9, cy - 28, 18, 56, 3, HOLE);
    box(cx - 28, cy - 9, 56, 18, 3, HOLE);
    rect(cx - 7, cy - 26, 14, 19, ON(UP) ? HILITE : LINE);
    rect(cx - 7, cy + 7, 14, 19, ON(DOWN) ? HILITE : LINE);
    rect(cx - 26, cy - 7, 19, 14, ON(LEFT) ? HILITE : LINE);
    rect(cx + 7, cy - 7, 19, 14, ON(RIGHT) ? HILITE : LINE);
    rect(cx - 7, cy - 7, 14, 14, LINE);
    for (int k = 0; k < 4; k++) {               /* arrows */
        rect(cx - k, cy - 21 + k, 2 * k + 1, 1, ON(UP) ? BG : TEXT);
        rect(cx - k, cy + 21 - k, 2 * k + 1, 1, ON(DOWN) ? BG : TEXT);
        rect(cx - 21 + k, cy - k, 1, 2 * k + 1, ON(LEFT) ? BG : TEXT);
        rect(cx + 21 - k, cy - k, 1, 2 * k + 1, ON(RIGHT) ? BG : TEXT);
    }
    /* START, on the joint */
    box(142, 74, 36, 14, 4, ON(START) ? HILITE : HOLE);
    text_c("START", 160, 78, 0, ON(START) ? BG : TEXT);
    /* B on top, A right, I at the bottom, II left */
    cx = 240;
    round_button("B", cx, cy - 22, ON(B) ? 255 : 0, HILITE);
    round_button("A", cx + 24, cy, ON(A) ? 255 : 0, HILITE);
    round_button("I", cx, cy + 22, i, GOOD);
    round_button("II", cx - 24, cy, ii, RED);
}

static void raw_value(int v, int cx) {
    char s[8] = "RAW ";
    put_num(s + 4, v);
    text_c(s, cx, 197, 0, DIM);
}

static void twist(int v) {
    int n = v < 128 ? -percent(128 - v, 128) : percent(v - 128, 127);
    int x0 = 12, w = 173, mid = x0 + w / 2, half = w / 2;
    char s[8], *p = s;
    text("TWIST", x0, 127, 0, TEXT);
    text_r(n < 0 ? "LEFT" : n > 0 ? "RIGHT" : "CENTER", x0 + w, 127, 0, ACCENT);
    rect(x0, 138, w, 10, LINE);
    int len = (n < 0 ? -n : n) * half / 100;
    rect(n < 0 ? mid - len : mid + 1, 138, len, 10, ACCENT);
    rect(mid, 135, 1, 16, TEXT);
    text("-100", x0, 153, 0, DIM);
    text_c("0", mid + 1, 153, 0, DIM);
    text_r("+100", x0 + w, 153, 0, DIM);
    if (n) *p++ = n < 0 ? '-' : '+';
    p = put_num(p, n < 0 ? -n : n);
    *p++ = '%'; *p = 0;
    text_c(s, mid, 165, 2, TEXT);
    raw_value(v, mid);
}

static void pressure(const char *name, int x, int v, u32 col) {
    int n = percent(v, 255);
    char s[8], *p = put_num(s, n);
    *p++ = '%'; *p = 0;
    text_c(name, x + 26, 127, 0, TEXT);
    rect(x, 138, 52, 10, LINE);
    rect(x, 138, 52 * n / 100, 10, col);
    text("0", x, 153, 0, DIM);
    text_r("100", x + 52, 153, 0, DIM);
    text_c(s, x + 26, 172, 1, TEXT);
    raw_value(v, x + 26);
}

static void hex2(char *s, int v) {
    s[0] = "0123456789ABCDEF"[v >> 4 & 15];
    s[1] = "0123456789ABCDEF"[v & 15];
}

int main(void) {
    int missing = 0;
    I_MASK = 0;
    gpu_init();
    for (;;) {
        pad_read();
        int ok = pad_len == 8 && pad[0] == 0x23;
        missing = ok ? 0 : missing + 1;
        u32 down = ok ? ~(pad[2] | pad[3] << 8) & 0xFFFF : 0;
        int i = pad[5], ii = pad[6], l = pad[7], tw = pad[4];
        if (!ok) { i = ii = l = 0; tw = 128; }

        frame_begin();
        text("NEGCON TEST", 12, 9, 1, TEXT);
        text_r("PORT 1", 308, 13, 0, DIM);
        controller(down, i, ii, l);
        twist(tw);
        pressure("I", 196, i, GOOD);
        pressure("II", 256, ii, RED);
        if (missing > 10) {                     /* not for a single missed read */
            box(12, 211, 296, 20, 4, WARN);
            if (pad_len) {
                char s[] = "NOT A NEGCON: CONTROLLER ID ..";
                hex2(s + 28, pad[0]);
                text_c(s, 160, 218, 0, BG);
            } else {
                text_c("NO CONTROLLER IN PORT 1", 160, 218, 0, BG);
            }
        } else {
            box(12, 211, 296, 20, 4, BOX);
            text("START + LIVE", 20, 218, 0, ACCENT);
            text_r("EXIT", 300, 218, 0, TEXT);
        }
        frame_end();
    }
}
