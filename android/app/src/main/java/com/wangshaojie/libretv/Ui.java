package com.wangshaojie.libretv;
import android.app.*;
import android.content.*;
import android.content.res.*;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.*;
import android.os.Build;
import android.view.*;
import android.widget.*;

/**
 * 全局设计系统 ——「BestBox · Apple TV+ 液态玻璃质感 + Disney+ 侧栏」。
 *
 * 视觉原则：
 *   1. Apple TV+ 深邃午夜影院渐变画布 (#131A2C → #090B11 → #06070B)，让所有毛玻璃容器自然透出景深。
 *   2. 液态毛玻璃容器：半透明暗夜玻璃底 + 顶部微弱高光渐变 + 1dp 细腻玻璃高光描边 (0x2EFFFFFF)。
 *   3. Apple TV+ 标志性聚焦反馈：主操作与聚焦态呈纯净磨砂白实心 (#F5F5F7) 配深炭黑字，
 *      海报与卡片呈 2.5dp 冰白镜面边框 + 柔和玻璃提亮 + 1.05x 弹性缩放。
 */
final class Ui {
    static final int
        BG           = Color.rgb(9, 11, 16),     // #090B10 Apple TV+ 深曜石底色
        NAV_BG       = Color.rgb(12, 15, 24),    // #0C0F18 Disney+ 玻璃侧栏底色
        SURFACE      = Color.rgb(22, 26, 36),    // #161A24 毛玻璃浮层容器
        CARD         = Color.rgb(26, 31, 44),    // #1A1F2C 半透玻璃卡片底
        CARD_FOCUSED = Color.rgb(42, 49, 68),    // #2A3144 聚焦玻璃抬升层
        CHIP         = Color.rgb(34, 40, 56),    // #222838 玻璃胶囊底
        LINE         = Color.rgb(54, 62, 82),    // #363E52 玻璃微亮分割线
        GLASS_FILL   = 0x22FFFFFF,               // 通用磨砂玻璃半透白底
        GLASS_HI     = 0x38FFFFFF,               // 玻璃高光抬升
        GLASS_RIM    = 0x30FFFFFF,               // 1dp 镜面高光描边
        GLASS_DARK   = 0xCC121622,               // 深色烟熏玻璃容器
        TEXT         = Color.rgb(245, 245, 247), // #F5F5F7 Apple 主白文字
        MUTED        = Color.rgb(158, 164, 176), // #9EA4B0 Apple 次要文字
        FAINT        = Color.rgb(110, 116, 130), // #6E7482 辅助提示
        ACCENT       = Color.rgb(10, 132, 255),  // #0A84FF Apple TV+ 冰蓝强调色
        ACCENT_LIGHT = Color.rgb(100, 181, 255), // #64B5FF 冰蓝高光
        ACCENT_DEEP  = Color.rgb(0, 102, 214),   // #0066D6 深蓝按压态
        ACCENT_SOFT  = Color.rgb(22, 48, 82),    // #163052 冰蓝玻璃选中底
        ON_ACCENT    = Color.rgb(255, 255, 255), // 纯白
        ON_WHITE     = Color.rgb(11, 13, 18),    // 聚焦纯白胶囊上的深黑文字
        GOOGLE_RED   = Color.rgb(255, 69, 58),   // #FF453A Apple Red (LIVE)
        GOOGLE_GREEN = Color.rgb(48, 209, 88),   // #30D158 Apple Green (健康/IPv4)
        GOOGLE_YELLOW= Color.rgb(255, 214, 10),  // #FFD60A Apple Gold (评分)
        FOCUS_RING   = Color.rgb(245, 247, 250), // #F5F7FA Apple TV+ 纯白焦点环
        RATING       = Color.rgb(255, 214, 10),  // #FFD60A 评分金
        WARN         = Color.rgb(255, 214, 10),
        BAD          = Color.rgb(255, 105, 97),
        DARK         = Color.rgb(7, 9, 13),
        DARK_CARD    = Color.rgb(20, 24, 34);

    private static volatile String cachedUiMode;

    static int dp(Context c,int n){return Math.round(c.getResources().getDisplayMetrics().density*n);}

    /** 读取界面模式偏好：auto（自动检测）/ tv（电视大屏）/ pad（安卓平板触控）/ phone（安卓手机触控） */
    static String uiMode(Context c){
        String m=cachedUiMode;
        if(m==null){
            String defMode = (BuildConfig.DEFAULT_UI_MODE == null || BuildConfig.DEFAULT_UI_MODE.isEmpty())
                    ? "auto" : BuildConfig.DEFAULT_UI_MODE;
            m=c.getApplicationContext().getSharedPreferences("libretv",Context.MODE_PRIVATE).getString("ui-mode",defMode);
            cachedUiMode=m;
        }
        return m;
    }

    static void setUiMode(Context c,String mode){
        String normalized=("tv".equals(mode)||"pad".equals(mode)||"phone".equals(mode))?mode:"auto";
        cachedUiMode=normalized;
        c.getApplicationContext().getSharedPreferences("libretv",Context.MODE_PRIVATE)
                .edit().putString("ui-mode",normalized).apply();
    }

    static boolean isSystemTv(Context c){
        UiModeManager mgr=(UiModeManager)c.getSystemService(Context.UI_MODE_SERVICE);
        return mgr!=null&&mgr.getCurrentModeType()==Configuration.UI_MODE_TYPE_TELEVISION;
    }

    static boolean isSystemTablet(Context c){
        return c.getResources().getConfiguration().smallestScreenWidthDp>=600;
    }

    static boolean resolveTv(String mode,boolean systemTv){
        if("tv".equals(mode))return true;
        if("phone".equals(mode)||"pad".equals(mode))return false;
        return systemTv;
    }

    static boolean resolveTablet(String mode,boolean systemTv,boolean systemTablet){
        if("pad".equals(mode))return true;
        if("tv".equals(mode)||"phone".equals(mode))return false;
        return !systemTv&&systemTablet;
    }

    static boolean tv(Context c){return resolveTv(uiMode(c),isSystemTv(c));}
    static boolean tablet(Context c){return resolveTablet(uiMode(c),isSystemTv(c),isSystemTablet(c));}
    static boolean wide(Context c){return tv(c)||tablet(c);}

    /** 圆角色块（默认 10dp 圆角；stroke != 0 时画 1dp 细描边）。 */
    static GradientDrawable shape(int color,int stroke){return shape(color,stroke,10);}
    static GradientDrawable shape(int color,int stroke,int radiusDp){
        GradientDrawable d=new GradientDrawable();
        d.setColor(color);
        if(radiusDp>0)d.setCornerRadius(radiusDp*2f);
        if(stroke!=0)d.setStroke(2,stroke);
        return d;
    }
    /** 像素级精确圆角与描边（需要 Context 换算 dp）。 */
    static GradientDrawable rounded(Context c,int color,int strokeColor,int strokeDp,int radiusDp){
        GradientDrawable d=new GradientDrawable();
        d.setColor(color);
        if(radiusDp>0)d.setCornerRadius(dp(c,radiusDp));
        if(strokeColor!=0&&strokeDp>0)d.setStroke(dp(c,strokeDp),strokeColor);
        return d;
    }

    /** 海报圆角裁剪（API 21+ 原生 ViewOutlineProvider）。 */
    static void clipRound(final View v,final int radiusDp){
        if(Build.VERSION.SDK_INT<21)return;
        if(radiusDp<=0){v.setClipToOutline(false);return;}
        final float r=dp(v.getContext(),radiusDp);
        v.setClipToOutline(true);
        v.setOutlineProvider(new ViewOutlineProvider(){
            public void getOutline(View view,android.graphics.Outline outline){
                outline.setRoundRect(0,0,view.getWidth(),view.getHeight(),r);
            }
        });
    }

    static void elevate(View v,float amount){}

    static GradientDrawable fade(Context c,GradientDrawable.Orientation o,int from,int to){
        GradientDrawable d=new GradientDrawable(o,new int[]{from,to});
        return d;
    }

    static GradientDrawable pill(Context c,int color){
        GradientDrawable d=new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(c,999));
        return d;
    }

    static GradientDrawable circle(int color){
        GradientDrawable d=new GradientDrawable();
        d.setColor(color);
        d.setShape(GradientDrawable.OVAL);
        return d;
    }

    /** 播放页的深色浮层面板：高不透明度深灰 + 精致圆角 + 微弱描边。 */
    static GradientDrawable glass(int fill,int stroke,int radiusDp){
        GradientDrawable d=new GradientDrawable();
        d.setColor(0xE6000000|(fill&0x00FFFFFF));
        if(radiusDp>0)d.setCornerRadius(radiusDp*1.5f);
        if(stroke!=0)d.setStroke(1,stroke);
        return d;
    }

    static final class TrackDrawable extends android.graphics.drawable.Drawable{
        private final android.graphics.Paint paint=new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final int color;private final float heightPx;
        TrackDrawable(int color,float heightPx){this.color=color;this.heightPx=heightPx;}
        @Override public void draw(android.graphics.Canvas canvas){
            android.graphics.Rect b=getBounds();
            if(b.width()<=0||b.height()<=0)return;
            float cy=(b.top+b.bottom)/2f,h=heightPx/2f;
            paint.setShader(null);paint.setColor(color);
            canvas.drawRoundRect(b.left,cy-h,b.right,cy+h,h,h,paint);
        }
        @Override protected void onBoundsChange(android.graphics.Rect b){}
        @Override public void setAlpha(int alpha){paint.setAlpha(alpha);}
        @Override public void setColorFilter(android.graphics.ColorFilter colorFilter){paint.setColorFilter(colorFilter);}
        @Override public int getOpacity(){return android.graphics.PixelFormat.TRANSLUCENT;}
    }

    static final class BarDrawable extends android.graphics.drawable.Drawable{
        private final android.graphics.Paint paint=new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final int startColor,endColor;private final float heightPx;
        BarDrawable(int startColor,int endColor,float heightPx){this.startColor=startColor;this.endColor=endColor;this.heightPx=heightPx;}
        @Override public void draw(android.graphics.Canvas canvas){
            android.graphics.Rect b=getBounds();
            if(b.width()<=0||b.height()<=0)return;
            float cy=(b.top+b.bottom)/2f,h=heightPx/2f;
            paint.setShader(new android.graphics.LinearGradient(b.left,cy,b.right,cy,startColor,endColor,android.graphics.Shader.TileMode.CLAMP));
            canvas.drawRoundRect(b.left,cy-h,b.right,cy+h,h,h,paint);
        }
        @Override protected void onBoundsChange(android.graphics.Rect b){}
        @Override public void setAlpha(int alpha){paint.setAlpha(alpha);}
        @Override public void setColorFilter(android.graphics.ColorFilter colorFilter){paint.setColorFilter(colorFilter);}
        @Override public int getOpacity(){return android.graphics.PixelFormat.TRANSLUCENT;}
    }

    static android.graphics.drawable.Drawable progressBar(int trackColor,int startColor,int endColor,int heightPx){
        android.graphics.drawable.ClipDrawable clip=new android.graphics.drawable.ClipDrawable(new BarDrawable(startColor,endColor,heightPx),android.view.Gravity.START,android.graphics.drawable.ClipDrawable.HORIZONTAL);
        LayerDrawable l=new LayerDrawable(new android.graphics.drawable.Drawable[]{new TrackDrawable(trackColor,heightPx),clip});
        l.setId(0,android.R.id.background);l.setId(1,android.R.id.progress);
        return l;
    }

    public static final class RingDrawable extends android.graphics.drawable.Drawable{
        private final android.graphics.Paint paint=new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final int color;private final float strokePx;
        RingDrawable(int color,float strokePx){this.color=color;this.strokePx=strokePx;}
        @Override public void draw(android.graphics.Canvas canvas){
            android.graphics.Rect b=getBounds();
            if(b.width()<=0||b.height()<=0)return;
            float r=Math.min(b.width(),b.height())/2f-strokePx/2f;
            if(r<=0)return;
            float cx=b.exactCenterX(),cy=b.exactCenterY();
            paint.setShader(null);paint.setStyle(android.graphics.Paint.Style.STROKE);
            paint.setStrokeWidth(strokePx);paint.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            // Apple TV+ 极简纯净磨砂白旋转弧
            paint.setColor(0xFFF5F5F7);
            paint.setAlpha(235);
            canvas.drawArc(cx-r,cy-r,cx+r,cy+r,-90f,220f,false,paint);
            paint.setColor(0x44FFFFFF);
            canvas.drawArc(cx-r,cy-r,cx+r,cy+r,130f,140f,false,paint);
        }
        @Override protected void onBoundsChange(android.graphics.Rect b){}
        @Override public void setAlpha(int alpha){paint.setAlpha(alpha);}
        @Override public void setColorFilter(android.graphics.ColorFilter colorFilter){paint.setColorFilter(colorFilter);}
        @Override public int getOpacity(){return android.graphics.PixelFormat.TRANSLUCENT;}
    }

    static android.graphics.drawable.Drawable grain(final Context c){return null;}

    /**
     * Apple TV+ 液态玻璃景深画布：
     *   深曜石底色叠加左上蓝宝石影院柔光与右下暗紫光晕，让前景所有半透磨砂玻璃容器透出真实折射层次。
     */
    static Drawable appleBackdrop() {
        GradientDrawable base = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF0E1528, 0xFF090C16, 0xFF06070D});
        GradientDrawable glowTopLeft = new GradientDrawable();
        glowTopLeft.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        glowTopLeft.setGradientCenter(0.18f, 0.14f);
        glowTopLeft.setGradientRadius(980f);
        glowTopLeft.setColors(new int[]{0x422B59B0, 0x18193164, 0x00000000});

        GradientDrawable glowBottomRight = new GradientDrawable();
        glowBottomRight.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        glowBottomRight.setGradientCenter(0.86f, 0.84f);
        glowBottomRight.setGradientRadius(920f);
        glowBottomRight.setColors(new int[]{0x3858288A, 0x142A1548, 0x00000000});

        return new LayerDrawable(new Drawable[]{base, glowTopLeft, glowBottomRight});
    }

    /** 液态磨砂玻璃圆角块：自上而下通透镜面渐变 + 1dp 高光玻璃边。 */
    static GradientDrawable glassRect(Context c, int topColor, int bottomColor, int strokeColor, int strokeDp, int radiusDp) {
        GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{topColor, bottomColor});
        if (radiusDp > 0) d.setCornerRadius(dp(c, radiusDp));
        if (strokeColor != 0 && strokeDp > 0) d.setStroke(dp(c, strokeDp), strokeColor);
        return d;
    }

    /**
     * Apple TV+ 液态玻璃卡片焦点态：
     *   常态 = 烟熏半透磨砂玻璃（顶部微反光渐变）+ 1dp 细腻玻璃折光描边
     *   聚焦 / 选中 = 通透液态玻璃提亮层 + 2.5dp 冰白镜面高光环
     */
    static StateListDrawable focus(){
        StateListDrawable d=new StateListDrawable();
        GradientDrawable hi=new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x54FFFFFF, 0x2BFFFFFF, 0x1CFFFFFF});
        hi.setCornerRadius(30f);
        hi.setStroke(5, FOCUS_RING);
        GradientDrawable norm=new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x2EFFFFFF, 0x16FFFFFF, 0x0EFFFFFF});
        norm.setCornerRadius(30f);
        norm.setStroke(2, 0x38FFFFFF);
        for(int state:new int[]{android.R.attr.state_focused,android.R.attr.state_selected,android.R.attr.state_activated,android.R.attr.state_pressed}){
            d.addState(new int[]{state},hi);
        }
        d.addState(new int[]{},norm);
        return d;
    }

    /** 液态玻璃流光 B ▶ 品牌徽标（用于侧边栏左上角，与桌面图标视觉一脉相承）。 */
    static final class BrandEmblemDrawable extends android.graphics.drawable.Drawable {
        private final android.graphics.Paint paint=new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final int size;
        BrandEmblemDrawable(int size){this.size=size;}
        @Override public void draw(android.graphics.Canvas canvas){
            android.graphics.Rect b=getBounds();
            if(b.width()<=0||b.height()<=0)return;
            canvas.save();
            canvas.translate(b.left,b.top);
            float w=b.width(), h=b.height();
            float r=Math.min(w,h)*0.24f;
            // 深曜石底 + 微光描边
            paint.setShader(new android.graphics.LinearGradient(0,0,w,h,0xFF0A0F1F,0xFF151B32,android.graphics.Shader.TileMode.CLAMP));
            paint.setStyle(android.graphics.Paint.Style.FILL);
            canvas.drawRoundRect(1f,1f,w-1f,h-1f,r,r,paint);
            paint.setShader(null);
            paint.setStyle(android.graphics.Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1.2f,h*0.03f));
            paint.setColor(0x40FFFFFF);
            canvas.drawRoundRect(1f,1f,w-1f,h-1f,r,r,paint);
            // 发光渐变 B ▶ 棱镜轮廓（电光青 → 宝石蓝 → 霓虹紫粉）
            paint.setShader(new android.graphics.LinearGradient(w*0.2f,h*0.18f,w*0.84f,h*0.82f,
                    new int[]{0xFF38E2FF,0xFF3B82F6,0xFFC056FF,0xFFFF7EB3},
                    new float[]{0f,0.38f,0.72f,1f},android.graphics.Shader.TileMode.CLAMP));
            paint.setStyle(android.graphics.Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(2.6f,h*0.105f));
            paint.setStrokeJoin(android.graphics.Paint.Join.ROUND);
            paint.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            android.graphics.Path tri=new android.graphics.Path();
            tri.moveTo(w*0.28f,h*0.22f);
            tri.lineTo(w*0.78f,h*0.50f);
            tri.lineTo(w*0.28f,h*0.78f);
            tri.close();
            canvas.drawPath(tri,paint);
            // B 中央双弧隔筋，形成 B 与 ▶ 融合造型
            android.graphics.Path rib=new android.graphics.Path();
            rib.moveTo(w*0.28f,h*0.50f);
            rib.quadTo(w*0.56f,h*0.50f,w*0.54f,h*0.36f);
            rib.moveTo(w*0.28f,h*0.50f);
            rib.quadTo(w*0.56f,h*0.50f,w*0.54f,h*0.64f);
            paint.setStrokeWidth(Math.max(1.8f,h*0.07f));
            canvas.drawPath(rib,paint);
            paint.setShader(null);
            canvas.restore();
        }
        @Override public int getIntrinsicWidth(){return size;}
        @Override public int getIntrinsicHeight(){return size;}
        @Override public void setAlpha(int alpha){paint.setAlpha(alpha);}
        @Override public void setColorFilter(android.graphics.ColorFilter cf){paint.setColorFilter(cf);}
        @Override public int getOpacity(){return android.graphics.PixelFormat.TRANSLUCENT;}
    }

    /** 键盘专用按键背景（纯粹 BT 式无白框圆角色块切换）。 */
    static StateListDrawable keyBg(Context c,boolean accent){
        StateListDrawable s=new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused},rounded(c,ACCENT,0,0,8));
        s.addState(new int[]{android.R.attr.state_pressed},rounded(c,ACCENT_DEEP,0,0,8));
        s.addState(new int[]{android.R.attr.state_selected},rounded(c,ACCENT_SOFT,0,0,8));
        s.addState(new int[]{},rounded(c,accent?ACCENT_SOFT:CHIP,0,0,8));
        return s;
    }

    static TextView text(Context c,String value,int size){TextView t=new TextView(c);t.setText(value);t.setTextSize(size);t.setTextColor(TEXT);t.setPadding(dp(c,8),dp(c,8),dp(c,8),dp(c,8));return t;}

    static Button button(Context c,String name,Runnable action){
        Button b=new Button(c);
        b.setText(name);b.setTextColor(TEXT);b.setTextSize(14);b.setAllCaps(false);
        b.setBackground(focus());b.setMinHeight(dp(c,44));b.setPadding(dp(c,16),0,dp(c,16),0);
        b.setOnClickListener(v->action.run());
        focusable(b,c);plain(b);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-2,dp(c,44));
        lp.setMargins(dp(c,4),dp(c,3),dp(c,4),dp(c,3));
        b.setLayoutParams(lp);
        return b;
    }

    static void focusable(View v,Context c){v.setFocusable(true);v.setFocusableInTouchMode(tv(c));}
    static void plain(Button b){if(Build.VERSION.SDK_INT>=21)b.setStateListAnimator(null);}
    static LinearLayout column(Context c){LinearLayout l=new LinearLayout(c);l.setOrientation(LinearLayout.VERTICAL);return l;}
    static TextView label(Context c,String value,int size,int color){TextView t=text(c,value,size);t.setTextColor(color);t.setPadding(0,0,0,0);return t;}
    static TextView heading(Context c,String value){TextView t=label(c,value,tv(c)?22:20,TEXT);t.setTypeface(null,Typeface.BOLD);return t;}
    static void padding(View v,int n){int p=dp(v.getContext(),n);v.setPadding(p,p,p,p);}
    static View gap(Context c,int height){View v=new View(c);v.setLayoutParams(new LinearLayout.LayoutParams(1,dp(c,height)));return v;}
    static LinearLayout row(Context c){LinearLayout l=new LinearLayout(c);l.setGravity(Gravity.CENTER_VERTICAL);return l;}
    static LinearLayout panel(Context c){LinearLayout l=column(c);l.setBackground(glassRect(c,0x28FFFFFF,0x14FFFFFF,GLASS_RIM,1,16));padding(l,16);return l;}
    static ScrollView scroll(Context c,View child){
        ScrollView s=new ScrollView(c);
        s.setFillViewport(true);s.setClipToPadding(true);s.setClipChildren(true);
        s.setVerticalScrollBarEnabled(false);
        s.setFocusable(false);s.setFocusableInTouchMode(false);
        s.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        s.addView(child);return s;
    }
    static HorizontalScrollView hScroll(Context c,View child){
        HorizontalScrollView h=new HorizontalScrollView(c);
        h.setHorizontalScrollBarEnabled(false);
        h.setFocusable(false);h.setFocusableInTouchMode(false);
        h.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        h.addView(child);return h;
    }

    /** 主按钮：BT 翡翠绿实心，聚焦柔和提亮（无白框） */
    static Button primary(Context c,String value,Runnable action){
        return primaryIcon(c,null,value,action);
    }

    /** 主按钮：Apple TV+ 标志性纯白磨砂胶囊（聚焦时纯白微放大，常态高透亮玻璃白） */
    static Button primaryIcon(Context c,String iconKey,String value,Runnable action){
        Button b=button(c,value,action);
        b.setTypeface(null,Typeface.BOLD);
        StateListDrawable states=new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused},rounded(c,0xFFFFFFFF,0x80FFFFFF,2,999));
        states.addState(new int[]{android.R.attr.state_pressed},rounded(c,0xFFD8DEE9,0,0,999));
        states.addState(new int[]{},glassRect(c,0x38FFFFFF,0x22FFFFFF,0x55FFFFFF,1,999));
        b.setBackground(states);
        b.setTextColor(new ColorStateList(
                new int[][]{{android.R.attr.state_focused},{android.R.attr.state_pressed},{-android.R.attr.state_focused}},
                new int[]{ON_WHITE,ON_WHITE,TEXT}));
        plain(b);
        if(iconKey!=null&&!iconKey.isEmpty()){
            final NavIcon ic=new NavIcon(iconKey,dp(c,17),TEXT);
            ic.setBounds(0,0,dp(c,17),dp(c,17));
            b.setCompoundDrawables(ic,null,null,null);
            b.setCompoundDrawablePadding(dp(c,7));
            b.setOnFocusChangeListener((v,focused)->{
                ic.setColor(focused?ON_WHITE:TEXT);
                if(tv(c))scale(v,focused?1.045f:1f);
            });
        } else {
            b.setOnFocusChangeListener((v,focused)->{if(tv(c))scale(v,focused?1.045f:1f);});
        }
        return b;
    }

    /**
     * 详情页 / 首页主行动按钮（Apple TV+ 标志性磨砂白主胶囊）：
     *   常态呈高辨识度磨砂玻璃白底，聚焦跃升为纯白实心高对比胶囊。
     */
    static Button actionPrimary(Context c,String iconKey,String value,Runnable action){
        Button b=button(c,value,action);
        b.setTypeface(null,Typeface.BOLD);
        StateListDrawable s=new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused},rounded(c,0xFFFFFFFF,0,0,999));
        s.addState(new int[]{android.R.attr.state_pressed},rounded(c,0xFFD8DEE9,0,0,999));
        s.addState(new int[]{},rounded(c,0xD9FFFFFF,0,0,999));
        b.setBackground(s);
        b.setTextColor(ON_WHITE);
        if(iconKey!=null&&!iconKey.isEmpty()){
            final NavIcon ic=new NavIcon(iconKey,dp(c,16),ON_WHITE);
            ic.setBounds(0,0,dp(c,16),dp(c,16));
            b.setCompoundDrawables(ic,null,null,null);
            b.setCompoundDrawablePadding(dp(c,7));
        }
        b.setOnFocusChangeListener((v,focused)->{if(tv(c))scale(v,focused?1.055f:1f);});
        plain(b);
        return b;
    }

    /** 次级按钮：Apple TV+ 液态玻璃胶囊，聚焦反转为纯净亮白 */
    static Button outline(Context c,String value,Runnable action){
        return outlineIcon(c,null,value,action);
    }

    /** 带矢量图标的玻璃次级按钮 */
    static Button outlineIcon(Context c,String iconKey,String value,Runnable action){
        Button b=button(c,value,action);
        StateListDrawable s=new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused},rounded(c,0xFFFFFFFF,0,0,999));
        s.addState(new int[]{android.R.attr.state_pressed},rounded(c,0xFFD8DEE9,0,0,999));
        s.addState(new int[]{},glassRect(c,0x28FFFFFF,0x14FFFFFF,GLASS_RIM,1,999));
        b.setBackground(s);
        b.setTextColor(new ColorStateList(
                new int[][]{{android.R.attr.state_focused},{-android.R.attr.state_focused}},
                new int[]{ON_WHITE,TEXT}));
        if(iconKey!=null&&!iconKey.isEmpty()){
            final NavIcon ic=new NavIcon(iconKey,dp(c,16),TEXT);
            ic.setBounds(0,0,dp(c,16),dp(c,16));
            b.setCompoundDrawables(ic,null,null,null);
            b.setCompoundDrawablePadding(dp(c,7));
            b.setOnFocusChangeListener((v,focused)->{
                ic.setColor(focused?ON_WHITE:TEXT);
                if(tv(c))scale(v,focused?1.045f:1f);
            });
        } else {
            b.setOnFocusChangeListener((v,focused)->{if(tv(c))scale(v,focused?1.045f:1f);});
        }
        return b;
    }

    /**
     * 弹窗专用按钮（Apple TV+ 玻璃胶囊，聚焦纯白或柔和告警红）。
     */
    static Button dialogButton(Context c,String value,boolean danger,Runnable action){
        return dialogButton(c,value,null,danger,action);
    }

    /** 带图标的弹窗按钮 */
    static Button dialogButton(Context c,String value,String iconKey,boolean danger,Runnable action){
        Button b=button(c,value,action);
        b.setTypeface(null,Typeface.BOLD);
        int hi=danger?GOOGLE_RED:0xFFFFFFFF;
        int focusText=danger?ON_ACCENT:ON_WHITE;
        int restColor=danger?BAD:TEXT;
        StateListDrawable s=new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused},rounded(c,hi,0,0,999));
        s.addState(new int[]{android.R.attr.state_pressed},rounded(c,hi,0,0,999));
        s.addState(new int[]{},glassRect(c,0x24FFFFFF,0x12FFFFFF,GLASS_RIM,1,999));
        b.setBackground(s);
        b.setTextColor(new ColorStateList(
                new int[][]{{android.R.attr.state_focused},{android.R.attr.state_pressed},{-android.R.attr.state_focused}},
                new int[]{focusText,focusText,restColor}));
        if(iconKey!=null&&!iconKey.isEmpty()){
            final NavIcon ic=new NavIcon(iconKey,dp(c,16),restColor);
            ic.setBounds(0,0,dp(c,16),dp(c,16));
            b.setCompoundDrawables(ic,null,null,null);
            b.setCompoundDrawablePadding(dp(c,6));
            b.setOnFocusChangeListener((v,focused)->ic.setColor(focused?focusText:restColor));
        }
        plain(b);
        return b;
    }

    /** 弱强调按钮：Apple TV+ 磨砂玻璃胶囊 */
    static Button soft(Context c,String value,Runnable action){
        return softIcon(c,null,value,action);
    }

    /** 带矢量图标的工具栏玻璃按钮 */
    static Button softIcon(Context c,String iconKey,String value,Runnable action){
        Button b=button(c,value,action);
        b.setTextSize(13);
        StateListDrawable s=new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused},rounded(c,0xFFFFFFFF,0,0,999));
        s.addState(new int[]{android.R.attr.state_selected},glassRect(c,0x3DFFFFFF,0x26FFFFFF,0x66FFFFFF,1,999));
        s.addState(new int[]{},glassRect(c,0x20FFFFFF,0x10FFFFFF,GLASS_RIM,1,999));
        b.setBackground(s);
        b.setTextColor(new ColorStateList(
                new int[][]{{android.R.attr.state_focused},{android.R.attr.state_selected},{-android.R.attr.state_focused}},
                new int[]{ON_WHITE,TEXT,TEXT}));
        if(iconKey!=null&&!iconKey.isEmpty()){
            final NavIcon ic=new NavIcon(iconKey,dp(c,15),TEXT);
            ic.setBounds(0,0,dp(c,15),dp(c,15));
            b.setCompoundDrawables(ic,null,null,null);
            b.setCompoundDrawablePadding(dp(c,6));
            b.setOnFocusChangeListener((v,focused)->ic.setColor(focused?ON_WHITE:TEXT));
        }
        return b;
    }

    /** 面板分组小标题（带 15dp 图标 + 13sp 柔和文字，用于筛选维度标题） */
    static LinearLayout sectionTag(Context c,String iconKey,String title){
        LinearLayout r=row(c);
        if(iconKey!=null&&!iconKey.isEmpty()){
            ImageView iv=new ImageView(c);
            iv.setImageDrawable(new NavIcon(iconKey,dp(c,15),ACCENT_LIGHT));
            iv.setScaleType(ImageView.ScaleType.CENTER);
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(c,16),dp(c,16));
            lp.setMargins(0,0,dp(c,6),0);
            r.addView(iv,lp);
        }
        TextView t=label(c,title,13,MUTED);
        t.setTypeface(null,Typeface.BOLD);
        r.addView(t);
        return r;
    }

    /** 文字按钮：Apple TV+ 玻璃文字胶囊，聚焦纯净磨砂白 */
    static Button link(Context c,String value,Runnable action){
        Button b=button(c,value,action);
        b.setTextSize(13);b.setPadding(dp(c,12),0,dp(c,12),0);b.setMinHeight(dp(c,34));
        StateListDrawable s=new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused},rounded(c,0xFFFFFFFF,0,0,999));
        s.addState(new int[]{},shape(0x00000000,0,0));
        b.setBackground(s);
        b.setTextColor(new ColorStateList(
                new int[][]{{android.R.attr.state_focused},{-android.R.attr.state_focused}},
                new int[]{ON_WHITE,0xCCF5F5F7}));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-2,dp(c,34));
        lp.setMargins(dp(c,3),dp(c,3),dp(c,3),dp(c,3));
        b.setLayoutParams(lp);
        return b;
    }

    /**
     * 侧栏/底栏导航项 —— 纯净 BT 风格极窄图标栏（无白框、无溢出缩放）：
     *   常态：透明灰图标；当前页：柔和深灰圆角块 + 亮白图标；聚焦：纯翡翠绿圆角块 + 纯白图标。
     */
    static Button navigation(Context c,String name,String key,Runnable action){
        Button b=button(c,name,action);
        b.setBackground(navState(c));
        b.setTextColor(new ColorStateList(
                new int[][]{{android.R.attr.state_focused},{android.R.attr.state_selected},{-android.R.attr.state_selected}},
                new int[]{ON_ACCENT,TEXT,MUTED}));
        int iconSize=dp(c,tv(c)?22:20);
        final NavIcon icon=new NavIcon(key,iconSize);
        icon.setBounds(0,0,iconSize,iconSize);
        b.setTag(icon);
        b.setCompoundDrawables(null,icon,null,null);
        b.setGravity(Gravity.CENTER);
        b.setCompoundDrawablePadding(dp(c,tv(c)?3:2));
        b.setPadding(dp(c,4),dp(c,tv(c)?8:6),dp(c,4),dp(c,tv(c)?6:4));
        b.setTextSize(tv(c)?10:11);
        b.setSingleLine(true);
        b.setOnFocusChangeListener((v,focused)->icon.setColor(focused?ON_ACCENT:(b.isSelected()?TEXT:MUTED)));
        return b;
    }

    static void selectNav(Button b,boolean selected){
        b.setSelected(selected);
        Object tag=b.getTag();
        if(tag instanceof NavIcon)((NavIcon)tag).setColor(b.isFocused()?ON_ACCENT:(selected?TEXT:MUTED));
    }

    private static Drawable navState(Context c){
        StateListDrawable s=new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused},rounded(c,ACCENT,FOCUS_RING,2,18));
        s.addState(new int[]{android.R.attr.state_selected},rounded(c,ACCENT_SOFT,0,0,18));
        s.addState(new int[]{},shape(0x00000000,0,0));
        return s;
    }

    /** 极简小漏斗筛选图标按钮（与统一圆角矩形导航栏协调对齐，无缩放变形） */
    static Button filterIcon(Context c,boolean active,Runnable action){
        Button b=new Button(c);
        b.setSelected(active);
        StateListDrawable s=new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused},rounded(c,0xFFFFFFFF,0,0,14));
        s.addState(new int[]{android.R.attr.state_selected},glassRect(c,0x440A84FF,0x280A84FF,0x8864B5FF,1,14));
        s.addState(new int[]{},glassRect(c,0xCC181C26,0xB8111520,0x42FFFFFF,1,14));
        b.setBackground(s);
        b.setMinWidth(dp(c,48));b.setMinHeight(dp(c,48));b.setPadding(dp(c,12),0,dp(c,12),0);
        final NavIcon icon=new NavIcon("filter",dp(c,19),active?ACCENT_LIGHT:TEXT);
        icon.setBounds(0,0,dp(c,19),dp(c,19));
        b.setCompoundDrawables(icon,null,null,null);
        b.setGravity(Gravity.CENTER);b.setContentDescription("筛选");
        focusable(b,c);b.setOnClickListener(v->action.run());plain(b);
        b.setOnFocusChangeListener((v,focused)->icon.setColor(focused?ON_WHITE:(b.isSelected()?ACCENT_LIGHT:TEXT)));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(c,48),dp(c,48));
        lp.setMargins(dp(c,8),dp(c,3),dp(c,3),dp(c,3));
        b.setLayoutParams(lp);
        return b;
    }

    /** Apple TV+ 液态玻璃宫格磁贴卡片（用于「我的」个人中心） */
    static LinearLayout tvTile(Context c,String iconKey,String title,String subtitle,String badge,String contentDesc,Runnable action){
        LinearLayout card=column(c);
        card.setBackground(focus());
        card.setPadding(dp(c,16),dp(c,12),dp(c,16),dp(c,12));
        focusable(card,c);card.setClickable(true);
        card.setContentDescription(contentDesc);
        card.setOnClickListener(v->action.run());

        LinearLayout top=row(c);
        FrameLayout iconBox=new FrameLayout(c);
        iconBox.setBackground(glassRect(c,0x28FFFFFF,0x14FFFFFF,GLASS_RIM,1,12));
        final NavIcon icon=new NavIcon(iconKey,dp(c,20),TEXT);
        ImageView iv=new ImageView(c);
        iv.setImageDrawable(icon);
        iv.setScaleType(ImageView.ScaleType.CENTER);
        iconBox.addView(iv,new FrameLayout.LayoutParams(-1,-1));
        top.addView(iconBox,new LinearLayout.LayoutParams(dp(c,38),dp(c,38)));
        top.addView(new View(c),new LinearLayout.LayoutParams(0,1,1));
        if(badge!=null&&!badge.isEmpty()){
            TextView bView=label(c,badge,12,0xFFF5F5F7);
            bView.setTypeface(null,Typeface.BOLD);
            bView.setBackground(glassRect(c,0x33FFFFFF,0x1AFFFFFF,0x44FFFFFF,1,999));
            bView.setPadding(dp(c,10),dp(c,3),dp(c,10),dp(c,3));
            top.addView(bView);
        }
        card.addView(top);
        card.addView(gap(c,8));

        TextView t=label(c,title,15,TEXT);
        t.setTypeface(null,Typeface.BOLD);t.setSingleLine(true);t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        card.addView(t);
        card.addView(gap(c,2));

        TextView sub=label(c,subtitle,12,MUTED);
        sub.setSingleLine(true);sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        card.addView(sub);

        card.setOnFocusChangeListener((v,focused)->{
            iconBox.setBackground(focused?rounded(c,0xFFFFFFFF,0,0,12):glassRect(c,0x28FFFFFF,0x14FFFFFF,GLASS_RIM,1,12));
            icon.setColor(focused?ON_WHITE:TEXT);
            sub.setTextColor(focused?TEXT:MUTED);
            if(tv(c))scale(v,focused?1.025f:1f);
        });
        return card;
    }

    /**
     * BT 风格紧凑片源卡片（用于「源管理」大屏 2 列高效列表）：
     *   - 单张卡片仅 2 行信息（~68dp），1080p TV 一屏可同时浏览 10 个源
     *   - 无边框暗灰圆角 + 状态圆点 + 点播/直播迷你徽标 + 右侧耗时/健康状态
     *   - 停用态整体柔和降暗，聚焦态与「我的」宫格磁贴保持完全一致
     */
    static LinearLayout sourceCard(Context c,String name,String url,boolean live,boolean enabled,
                                   String stateText,int dotColor,int stateColor,String contentDesc,
                                   Runnable onClick,Runnable onQuickToggle){
        LinearLayout card=column(c);
        card.setBackground(focus());
        card.setPadding(dp(c,14),dp(c,10),dp(c,14),dp(c,10));
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setAlpha(enabled?1f:0.55f);
        focusable(card,c);card.setClickable(true);card.setLongClickable(true);
        card.setContentDescription(contentDesc);
        card.setOnClickListener(v->onClick.run());
        if(onQuickToggle!=null){
            card.setOnLongClickListener(v->{onQuickToggle.run();return true;});
            card.setOnKeyListener((v,keyCode,event)->{
                if(keyCode==android.view.KeyEvent.KEYCODE_MENU&&event.getAction()==android.view.KeyEvent.ACTION_UP){
                    onQuickToggle.run();return true;
                }
                return false;
            });
        }

        // 第 1 行：状态圆点 + 名称 + 类型微标签 + 右侧健康/启停状态
        LinearLayout top=row(c);
        View dot=new View(c);
        dot.setBackground(circle(dotColor));
        LinearLayout.LayoutParams dotLp=new LinearLayout.LayoutParams(dp(c,8),dp(c,8));
        dotLp.setMargins(0,0,dp(c,9),0);
        top.addView(dot,dotLp);

        TextView titleView=label(c,name,15,enabled?TEXT:MUTED);
        titleView.setTypeface(null,Typeface.BOLD);
        titleView.setSingleLine(true);
        titleView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        top.addView(titleView,new LinearLayout.LayoutParams(0,-2,1));

        TextView kind=label(c,live?"直播":"点播",10,live?ACCENT_LIGHT:MUTED);
        kind.setTypeface(null,Typeface.BOLD);
        kind.setBackground(rounded(c,live?ACCENT_SOFT:CHIP,0,0,6));
        kind.setPadding(dp(c,6),dp(c,2),dp(c,6),dp(c,2));
        LinearLayout.LayoutParams kindLp=new LinearLayout.LayoutParams(-2,-2);
        kindLp.setMargins(dp(c,8),0,dp(c,8),0);
        top.addView(kind,kindLp);

        TextView stateView=label(c,stateText,11,stateColor);
        stateView.setTypeface(null,Typeface.BOLD);
        stateView.setSingleLine(true);
        top.addView(stateView);

        card.addView(top);
        card.addView(gap(c,4));

        // 第 2 行：精简地址（与名称左对齐）
        TextView urlView=label(c,url,11,FAINT);
        urlView.setSingleLine(true);
        urlView.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        urlView.setPadding(dp(c,17),0,0,0);
        card.addView(urlView);

        card.setOnFocusChangeListener((v,focused)->{
            card.setAlpha(focused?1f:(enabled?1f:0.55f));
            urlView.setTextColor(focused?MUTED:FAINT);
        });
        return card;
    }

    /** 图标按钮（Apple TV+ 玻璃圆角方块，聚焦纯净亮白） */
    static Button icon(Context c,String key,String label,Runnable action){
        Button b=new Button(c);
        StateListDrawable s=new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused},rounded(c,0xFFFFFFFF,0,0,12));
        s.addState(new int[]{},glassRect(c,0x24FFFFFF,0x12FFFFFF,GLASS_RIM,1,12));
        b.setBackground(s);
        b.setMinWidth(dp(c,42));b.setMinHeight(dp(c,42));b.setPadding(dp(c,10),0,dp(c,10),0);
        final NavIcon icon=new NavIcon(key,dp(c,20),TEXT);
        icon.setBounds(0,0,dp(c,20),dp(c,20));
        b.setCompoundDrawables(icon,null,null,null);
        b.setGravity(Gravity.CENTER);b.setContentDescription(label);
        focusable(b,c);b.setOnClickListener(v->action.run());plain(b);
        b.setOnFocusChangeListener((v,focused)->icon.setColor(focused?ON_WHITE:TEXT));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(c,42),dp(c,42));
        lp.setMargins(dp(c,3),dp(c,3),dp(c,6),dp(c,3));
        b.setLayoutParams(lp);
        return b;
    }

    static TextView tag(Context c,String value){
        TextView t=text(c,value,12);t.setTextColor(MUTED);
        t.setBackground(rounded(c,CHIP,0,0,6));
        t.setPadding(dp(c,10),dp(c,4),dp(c,10),dp(c,4));t.setSingleLine(true);return t;
    }
    static TextView tagPair(Context c,String key,String value){
        TextView t=tag(c,key+" · "+value);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-2,-2);
        lp.setMargins(0,0,dp(c,8),0);t.setLayoutParams(lp);
        return t;
    }

    /** 可切换胶囊：Apple TV+ 液态玻璃胶囊，聚焦纯白、选中冰蓝高透玻璃 */
    static Button chipOutline(Context c,String name,boolean active,Runnable action){
        Button b=button(c,name,action);
        b.setTextSize(13);b.setSingleLine(true);b.setSelected(active);
        b.setMinHeight(dp(c,38));b.setPadding(dp(c,16),0,dp(c,16),0);
        StateListDrawable s=new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused},rounded(c,0xFFFFFFFF,0,0,999));
        s.addState(new int[]{android.R.attr.state_selected},glassRect(c,0x440A84FF,0x280A84FF,0x8864B5FF,1,999));
        s.addState(new int[]{},glassRect(c,0x1EFFFFFF,0x0EFFFFFF,GLASS_RIM,1,999));
        b.setBackground(s);
        b.setTextColor(new ColorStateList(
                new int[][]{{android.R.attr.state_focused},{android.R.attr.state_selected},{-android.R.attr.state_selected}},
                new int[]{ON_WHITE,TEXT,MUTED}));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-2,dp(c,38));
        lp.setMargins(dp(c,3),dp(c,3),dp(c,6),dp(c,3));
        b.setLayoutParams(lp);
        plain(b);
        b.setOnFocusChangeListener((v,focused)->{if(tv(c))focusLift(v,focused,1.06f);});
        return b;
    }

    /** 剧集方块按钮：Apple TV+ 磨砂玻璃方块，聚焦反白 */
    static Button chipSolid(Context c,String name,boolean active,Runnable action){
        Button b=button(c,name,action);
        b.setTextSize(13);b.setSingleLine(true);b.setSelected(active);
        StateListDrawable s=new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused},rounded(c,0xFFFFFFFF,0,0,10));
        s.addState(new int[]{android.R.attr.state_selected},glassRect(c,0x440A84FF,0x280A84FF,0x8864B5FF,1,10));
        s.addState(new int[]{},glassRect(c,0x1EFFFFFF,0x0EFFFFFF,GLASS_RIM,1,10));
        b.setBackground(s);
        b.setTextColor(new ColorStateList(
                new int[][]{{android.R.attr.state_focused},{android.R.attr.state_selected},{-android.R.attr.state_selected}},
                new int[]{ON_WHITE,TEXT,MUTED}));
        plain(b);
        b.setOnFocusChangeListener((v,focused)->{if(tv(c))focusLift(v,focused,1.05f);});
        return b;
    }

    static LinearLayout searchField(Context c,String hint,EditText field,Runnable action){
        LinearLayout row=new LinearLayout(c);row.setOrientation(LinearLayout.HORIZONTAL);
        int h=dp(c,tv(c)?48:46);
        EditText e=field!=null?field:input(c,hint);
        e.setBackground(null);e.setPadding(dp(c,14),0,dp(c,8),0);e.setSingleLine(true);
        e.setTextSize(16);e.setTextColor(TEXT);e.setHintTextColor(FAINT);
        if(e.getHint()==null||e.getHint().length()==0)e.setHint(hint);

        ImageButton clear=new ImageButton(c);
        NavIcon cross=new NavIcon("close",dp(c,18),MUTED);
        clear.setImageDrawable(cross);clear.setScaleType(ImageView.ScaleType.CENTER);
        clear.setPadding(0,0,0,0);clear.setBackground(null);clear.setContentDescription("清除搜索词");
        focusable(clear,c);clear.setVisibility(View.GONE);
        if(Build.VERSION.SDK_INT>=21)clear.setStateListAnimator(null);
        clear.setOnClickListener(v->e.setText(""));
        clear.setOnFocusChangeListener((v,focused)->{
            clear.setBackground(focused?rounded(c,ACCENT,ON_ACCENT,1,8):null);
            cross.setColor(focused?ON_ACCENT:MUTED);
        });

        LinearLayout inputBox=new LinearLayout(c);inputBox.setOrientation(LinearLayout.HORIZONTAL);inputBox.setGravity(Gravity.CENTER_VERTICAL);
        inputBox.setPadding(dp(c,4),0,dp(c,4),0);
        inputBox.setBackground(rounded(c,CARD,LINE,1,10));
        inputBox.addView(e,new LinearLayout.LayoutParams(0,-1,1));
        LinearLayout.LayoutParams clearLp=new LinearLayout.LayoutParams(dp(c,38),dp(c,38));
        inputBox.addView(clear,clearLp);
        LinearLayout.LayoutParams inLp=new LinearLayout.LayoutParams(0,h,1);
        inLp.setMargins(0,0,dp(c,8),0);
        row.addView(inputBox,inLp);

        ImageButton go=new ImageButton(c);
        NavIcon glass=new NavIcon("search",dp(c,22),ON_ACCENT);
        go.setImageDrawable(glass);go.setScaleType(ImageView.ScaleType.CENTER);
        go.setPadding(0,0,0,0);
        StateListDrawable goBg=new StateListDrawable();
        goBg.addState(new int[]{android.R.attr.state_focused},rounded(c,ACCENT_LIGHT,ON_ACCENT,2,10));
        goBg.addState(new int[]{},rounded(c,ACCENT,0,0,10));
        go.setBackground(goBg);go.setContentDescription("搜索");
        focusable(go,c);go.setOnClickListener(v->action.run());
        if(Build.VERSION.SDK_INT>=21)go.setStateListAnimator(null);
        row.addView(go,new LinearLayout.LayoutParams(dp(c,56),h));

        e.setOnFocusChangeListener((v,focused)->inputBox.setBackground(rounded(c,focused?CARD_FOCUSED:CARD,focused?ACCENT_LIGHT:LINE,focused?2:1,10)));
        e.addTextChangedListener(new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence s,int a,int b,int cc){}
            public void onTextChanged(CharSequence s,int a,int b,int cc){}
            public void afterTextChanged(android.text.Editable s){clear.setVisibility(s.length()==0?View.GONE:View.VISIBLE);}
        });
        clear.setVisibility(e.getText().length()==0?View.GONE:View.VISIBLE);
        e.setOnEditorActionListener((v,id,event)->{if(id==android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH){action.run();return true;}return false;});
        return row;
    }

    static LinearLayout topBar(Context c,String title,Runnable back,Runnable home){
        LinearLayout bar=row(c);
        bar.setPadding(dp(c,14),dp(c,10),dp(c,14),dp(c,10));
        if(back!=null)bar.addView(icon(c,"back","返回上一页",back));
        TextView titleView=heading(c,title);titleView.setSingleLine(true);titleView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        bar.addView(titleView,new LinearLayout.LayoutParams(0,-2,1));
        if(home!=null)bar.addView(icon(c,"home","回首页",home));
        return bar;
    }

    static void inset(android.app.Activity a,View root){
        root.setBackground(appleBackdrop());
        root.setOnApplyWindowInsetsListener((v,insets)->{safeInsets(v,insets);return insets;});
        if(tv(a))a.getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    static void insetDark(android.app.Activity a,View root){
        root.setBackgroundColor(DARK);
        root.setOnApplyWindowInsetsListener((v,insets)->{safeInsets(v,insets);return insets;});
        if(tv(a))a.getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    private static void safeInsets(View v,android.view.WindowInsets insets){try{applyInsets(v,insets);}catch(Throwable ignored){}}
    private static void applyInsets(View v,android.view.WindowInsets insets){
        int left,top,right,bottom;
        if(Build.VERSION.SDK_INT>=35){
            android.graphics.Insets bars=insets.getInsets(android.view.WindowInsets.Type.systemBars()|android.view.WindowInsets.Type.displayCutout());
            left=bars.left;top=bars.top;right=bars.right;bottom=bars.bottom;
            if(insets.isVisible(android.view.WindowInsets.Type.ime()))bottom=Math.max(bottom,insets.getInsets(android.view.WindowInsets.Type.ime()).bottom);
        }else{
            left=insets.getSystemWindowInsetLeft();top=insets.getSystemWindowInsetTop();
            right=insets.getSystemWindowInsetRight();bottom=insets.getSystemWindowInsetBottom();
        }
        v.setPadding(left,top,right,bottom);
    }

    // 8 组高级莫兰迪暗灰微渐变色板（无封面卡片按片名哈希稳定取色）
    private static final int[][] MORANDI_PALETTE = {
        {Color.rgb(52, 66, 80), Color.rgb(32, 40, 50)},   // 莫兰迪雾蓝
        {Color.rgb(46, 66, 60), Color.rgb(30, 42, 38)},   // 莫兰迪松绿
        {Color.rgb(62, 54, 74), Color.rgb(40, 34, 49)},   // 莫兰迪烟紫
        {Color.rgb(70, 56, 52), Color.rgb(46, 36, 34)},   // 莫兰迪陶灰
        {Color.rgb(49, 56, 76), Color.rgb(32, 37, 52)},   // 莫兰迪靛灰
        {Color.rgb(60, 66, 50), Color.rgb(39, 43, 33)},   // 莫兰迪橄榄
        {Color.rgb(72, 54, 63), Color.rgb(47, 35, 41)},   // 莫兰迪藕荷
        {Color.rgb(45, 65, 70), Color.rgb(29, 42, 46)}    // 莫兰迪青岩
    };

    /**
     * 为无封面海报生成高级莫兰迪色渐变底 + 居中大号首字 / 短台标（如 东、狂、CCTV3、CGTN）。
     */
    static void bindMorandiPlaceholder(Context c,FrameLayout art,LinearLayout placeholderBox,Catalog.Item item){
        String title=item==null||item.title==null?"":item.title.trim();
        int idx=Math.abs(title.hashCode())%MORANDI_PALETTE.length;
        int[] pair=MORANDI_PALETTE[idx];
        GradientDrawable bg=new GradientDrawable(GradientDrawable.Orientation.TL_BR,pair);
        bg.setCornerRadius(dp(c,8));
        art.setBackground(bg);

        if(placeholderBox.getChildCount()<3)return;
        TextView glyph=(TextView)placeholderBox.getChildAt(0);
        TextView kind=(TextView)placeholderBox.getChildAt(2);
        String mark=monogramOf(title);
        glyph.setText(mark);
        glyph.setTextSize(mark.length()<=1?38:(mark.length()<=3?24:18));
        String kindLabel=item!=null&&item.live?"LIVE":(item!=null&&!item.category.isEmpty()?item.category:"影视");
        kind.setText(kindLabel);
    }

    /** 提取优雅首字或短台标：CCTV-02→CCTV2、CCTV-5+→CCTV5+、CGTN/HBO 完整展示，中文取首个汉字。 */
    static String monogramOf(String title){
        if(title==null||title.trim().isEmpty())return "B";
        String s=title.trim();
        // 去掉开头的符号（如《、[）
        int start=0;
        while(start<s.length()&&!Character.isLetterOrDigit(s.charAt(start)))start++;
        if(start>=s.length())return s.substring(0,1);
        String rest=s.substring(start);
        // 规范化 CCTV-02 / CCTV-04 / CCTV-5+ / CCTV-13 为紧凑台标 CCTV2 / CCTV4 / CCTV5+ / CCTV13
        java.util.regex.Matcher m=java.util.regex.Pattern.compile("^(?i)CCTV[-\\s]*0*([0-9]{1,2}\\+?|4K|8K)").matcher(rest);
        if(m.find())return "CCTV"+m.group(1).toUpperCase(java.util.Locale.ROOT);
        // 其他英文/数字台标（如 CGTN, HBO, TVB, NHK）
        StringBuilder ascii=new StringBuilder();
        for(int i=0;i<rest.length()&&ascii.length()<6;i++){
            char ch=rest.charAt(i);
            if((ch>='A'&&ch<='Z')||(ch>='a'&&ch<='z')||(ch>='0'&&ch<='9')||ch=='+'){
                ascii.append(ch);
            }else if(ch=='-'&&ascii.length()>0&&ascii.length()<5){
                continue;
            }else break;
        }
        if(ascii.length()>=2){
            return ascii.toString().toUpperCase(java.util.Locale.ROOT);
        }
        return rest.substring(0,1);
    }

    /**
     * Infuse / Apple TV+ 纯净无边框阴影海报卡：
     *   - 彻底去除外层透明灰框，海报直铺满圆角（12dp）并自带立体投影阴影；
     *   - 聚焦时平滑弹性浮起（1.07x）+ 立体深阴影 + 仅在聚焦态出现极细柔和白光晕，常态零边框！
     */
    static View poster(Context c,Catalog.Item item,int width,Runnable click){
        LinearLayout card=column(c);
        card.setClipChildren(false);
        card.setClipToPadding(false);
        card.setBackground(null);
        card.setPadding(dp(c,2),dp(c,2),dp(c,2),dp(c,4));
        focusable(card,c);card.setClickable(true);card.setContentDescription(item.title);
        card.setOnClickListener(v->click.run());

        FrameLayout art=new FrameLayout(c);
        clipRound(art,12);
        if(Build.VERSION.SDK_INT>=21)art.setElevation(dp(c,8));

        // 优雅莫兰迪首字占位层（层级固定：index 0 = placeholderBox, index 1 = image, index 2 = rating）
        LinearLayout placeholderBox=column(c);
        placeholderBox.setGravity(Gravity.CENTER);
        placeholderBox.setPadding(dp(c,10),dp(c,10),dp(c,10),dp(c,10));
        TextView glyph=label(c,"",38,0xDDF3F6FA);
        glyph.setTypeface(null,Typeface.BOLD);
        glyph.setGravity(Gravity.CENTER);
        glyph.setSingleLine(true);
        placeholderBox.addView(glyph);
        View line=new View(c);
        line.setBackgroundColor(0x40FFFFFF);
        LinearLayout.LayoutParams lineLp=new LinearLayout.LayoutParams(dp(c,24),dp(c,2));
        lineLp.setMargins(0,dp(c,8),0,dp(c,6));
        placeholderBox.addView(line,lineLp);
        TextView kind=label(c,"",10,0x88E8EDF5);
        kind.setGravity(Gravity.CENTER);
        kind.setSingleLine(true);
        placeholderBox.addView(kind);
        bindMorandiPlaceholder(c,art,placeholderBox,item);
        art.addView(placeholderBox,new FrameLayout.LayoutParams(-1,-1));

        ImageView image=new ImageView(c);image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        art.addView(image,new FrameLayout.LayoutParams(-1,-1));

        String badgeText=cleanBadge(item.rating,item.year);
        TextView rating=label(c,badgeText,11,RATING);
        rating.setTypeface(null,Typeface.BOLD);
        rating.setBackground(rounded(c,0xB8090B10,0,0,7));
        rating.setPadding(dp(c,7),dp(c,2),dp(c,7),dp(c,2));
        FrameLayout.LayoutParams badge=new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.RIGHT);
        badge.setMargins(0,dp(c,6),dp(c,6),0);
        art.addView(rating,badge);
        if(badgeText.isEmpty())rating.setVisibility(View.GONE);
        // 4K / Dolby Vision / HDR 左上角 Infuse 风格技术徽标
        String techTag=extractCardTechTag(item.remarks);
        if(!techTag.isEmpty()){
            boolean isDv=techTag.contains("DV");
            TextView tech=label(c,techTag,10,0xFFFFFFFF);
            tech.setTypeface(null,Typeface.BOLD);
            tech.setBackground(rounded(c,isDv?0xCC7B2CBF:0xCC0A84FF,0,0,7));
            tech.setPadding(dp(c,6),dp(c,2),dp(c,6),dp(c,2));
            FrameLayout.LayoutParams tlp=new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.START);
            tlp.setMargins(dp(c,6),dp(c,6),0,0);
            art.addView(tech,tlp);
        }
        // 聚焦专属柔和阴影边框层（仅在聚焦/选中时亮起，常态完全透明无框！）
        View focusOverlay=new View(c);
        StateListDrawable fgStates=new StateListDrawable();
        GradientDrawable focusRim=new GradientDrawable();
        focusRim.setColor(0x00000000);
        focusRim.setCornerRadius(dp(c,12));
        focusRim.setStroke(dp(c,2),0xE6FFFFFF);
        fgStates.addState(new int[]{android.R.attr.state_focused},focusRim);
        fgStates.addState(new int[]{android.R.attr.state_selected},focusRim);
        fgStates.addState(new int[]{},new ColorDrawable(0x00000000));
        focusOverlay.setBackground(fgStates);
        focusOverlay.setDuplicateParentStateEnabled(true);
        art.setDuplicateParentStateEnabled(true);
        art.addView(focusOverlay,new FrameLayout.LayoutParams(-1,-1));

        if(!item.poster.isEmpty())Images.load(c,item.poster,image);

        // 纯净全幅海报卡（去除卡片下方文字，对标 Infuse / SenPlayer 极简海报墙视觉）
        card.addView(art,new LinearLayout.LayoutParams(-1,dp(c,width*148/100)));

        card.setOnFocusChangeListener((v,focused)->{
            if(tv(c)){
                focusLift(v,focused,1.07f);
                if(Build.VERSION.SDK_INT>=21)art.setElevation(dp(c,focused?22:8));
            }
        });
        return card;
    }

    private static String extractCardTechTag(String remarks){
        if(remarks==null||remarks.isEmpty())return "";
        String low=remarks.toLowerCase(java.util.Locale.ROOT);
        boolean is4k=low.contains("4k")||low.contains("8k")||low.contains("2160p");
        boolean isDv=low.contains("dolby vision")||low.contains("dovi")||low.contains("杜比视界");
        boolean isHdr=low.contains("hdr");
        if(is4k&&isDv)return "4K DV";
        if(isDv)return "DV";
        if(is4k&&isHdr)return "4K HDR";
        if(is4k)return "4K";
        if(isHdr)return "HDR";
        return "";
    }

    /**
     * IPTV6 风格 5 列实时预览电视台卡片（16:9 视频预览窗口 + 缓存帧 / 实时小窗视频容器 + 频道名）：
     *   - 预览容器 tag = "previewSlot"，供 MainActivity 将单实例静音 ExoPlayer TextureView 挂载进当前聚焦卡片。
     *   - 截图快照容器 tag = "previewThumb"，离开焦点后仍保留刚预览过的真实电视画面缩略图。
     */
    static LinearLayout livePreviewCard(Context c, Catalog.Item item, int cardWidthDp, boolean fav,
                                        String qualityTag, int routeCount, long latencyMs,
                                        android.graphics.Bitmap cachedThumb) {
        LinearLayout card = column(c);
        card.setBackground(focus());
        card.setPadding(dp(c, 5), dp(c, 5), dp(c, 5), dp(c, 8));

        int previewH = dp(c, Math.max(82, cardWidthDp * 9 / 16));
        FrameLayout viewport = new FrameLayout(c);
        clipRound(viewport, 10);
        String mark = monogramOf(item.title);
        int idx = Math.abs((item.title == null ? "" : item.title).hashCode()) % MORANDI_PALETTE.length;
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR, MORANDI_PALETTE[idx]);
        bg.setCornerRadius(dp(c, 10));
        viewport.setBackground(bg);

        // 0. 中心频道大台标（未预览前的精美电视频道封面）
        LinearLayout center = column(c);
        center.setGravity(Gravity.CENTER);
        TextView logo = label(c, mark, mark.length() <= 2 ? 22 : (mark.length() <= 5 ? 16 : 13), 0xECF8FAFC);
        logo.setTypeface(null, Typeface.BOLD);
        logo.setGravity(Gravity.CENTER);
        logo.setSingleLine(true);
        center.addView(logo);
        TextView grp = label(c, item.group.isEmpty() ? "LIVE" : item.group, 10, 0x99E2E8F0);
        grp.setGravity(Gravity.CENTER);
        grp.setSingleLine(true);
        center.addView(grp);
        viewport.addView(center, new FrameLayout.LayoutParams(-1, -1));

        // 1. 历史预览真实帧缩略图（离开焦点后持续展示真实直播画面截图）
        ImageView thumb = new ImageView(c);
        thumb.setTag("previewThumb");
        thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        if (cachedThumb != null && !cachedThumb.isRecycled()) {
            thumb.setImageBitmap(cachedThumb);
            thumb.setVisibility(View.VISIBLE);
        } else {
            thumb.setVisibility(View.GONE);
        }
        viewport.addView(thumb, new FrameLayout.LayoutParams(-1, -1));

        // 2. 实时静音小窗视频挂载槽（聚焦 450ms 后直接在此播放真实高清电视直播预览）
        FrameLayout videoSlot = new FrameLayout(c);
        videoSlot.setTag("previewSlot");
        viewport.addView(videoSlot, new FrameLayout.LayoutParams(-1, -1));

        // 3. 左上角直播/画质小标
        TextView liveTag = label(c, "IPv4 " + (qualityTag == null || qualityTag.isEmpty() ? "HD" : qualityTag), 9, 0xFF7CE8A0);
        liveTag.setTag("previewBadge");
        liveTag.setTypeface(null, Typeface.BOLD);
        liveTag.setBackground(rounded(c, 0xB8090C12, 0x5530D158, 1, 999));
        liveTag.setPadding(dp(c, 6), dp(c, 2), dp(c, 6), dp(c, 2));
        FrameLayout.LayoutParams ltLp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        ltLp.setMargins(dp(c, 6), dp(c, 6), 0, 0);
        viewport.addView(liveTag, ltLp);

        // 4. 右上角实时测活延迟
        if (latencyMs > 0) {
            TextView ms = label(c, latencyMs + "ms", 9, latencyMs < 900 ? 0xFF7CE8A0 : WARN);
            ms.setTypeface(null, Typeface.BOLD);
            ms.setBackground(rounded(c, 0xB8090C12, 0, 0, 999));
            ms.setPadding(dp(c, 6), dp(c, 2), dp(c, 6), dp(c, 2));
            FrameLayout.LayoutParams msLp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
            msLp.setMargins(0, dp(c, 6), dp(c, 6), 0);
            viewport.addView(ms, msLp);
        }

        card.addView(viewport, new LinearLayout.LayoutParams(-1, previewH));

        // 底部频道名称 + 线路数
        TextView titleView = label(c, (fav ? "★ " : "") + item.title, 13, TEXT);
        titleView.setTypeface(null, Typeface.BOLD);
        titleView.setSingleLine(true);
        titleView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        titleView.setPadding(dp(c, 5), dp(c, 7), dp(c, 4), 0);
        card.addView(titleView);

        String sub = routeCount > 1 ? (routeCount + " 条备用线路") : (item.group.isEmpty() ? "高清直播" : item.group);
        TextView subView = label(c, sub, 10, MUTED);
        subView.setSingleLine(true);
        subView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        subView.setPadding(dp(c, 5), dp(c, 2), dp(c, 4), 0);
        card.addView(subView);
        return card;
    }

    /**
     * Apple TV+ 液态玻璃直播频道卡片（用于统一「电视台」IPv4 高清列表）：
     *   左侧毛玻璃台标方块 + 频道名称 + 备援线路数 + 右侧 IPv4/HD/延迟玻璃胶囊。
     */
    static LinearLayout liveChannelCard(Context c, Catalog.Item item, boolean fav, boolean ipv4Badge,
                                        String qualityTag, int routeCount, long latencyMs, boolean failed) {
        LinearLayout card = row(c);
        card.setBackground(focus());
        card.setPadding(dp(c, 16), dp(c, 13), dp(c, 18), dp(c, 13));
        card.setGravity(Gravity.CENTER_VERTICAL);

        // 左侧圆角台标方块
        String mark = monogramOf(item.title);
        int idx = Math.abs((item.title == null ? "" : item.title).hashCode()) % MORANDI_PALETTE.length;
        GradientDrawable badgeBg = new GradientDrawable(GradientDrawable.Orientation.TL_BR, MORANDI_PALETTE[idx]);
        badgeBg.setCornerRadius(dp(c, 13));
        badgeBg.setStroke(1, 0x33FFFFFF);
        TextView logo = label(c, mark, mark.length() <= 2 ? 17 : (mark.length() <= 4 ? 13 : 11), 0xFFF8FAFC);
        logo.setTypeface(null, Typeface.BOLD);
        logo.setGravity(Gravity.CENTER);
        logo.setSingleLine(true);
        logo.setBackground(badgeBg);
        LinearLayout.LayoutParams logoLp = new LinearLayout.LayoutParams(dp(c, 58), dp(c, 44));
        logoLp.setMargins(0, 0, dp(c, 16), 0);
        card.addView(logo, logoLp);

        // 中间：频道名 + 分组/线路副标题
        LinearLayout mid = column(c);
        TextView titleView = label(c, (fav ? "★ " : "") + item.title, tv(c) ? 16 : 15, TEXT);
        titleView.setTypeface(null, Typeface.BOLD);
        titleView.setSingleLine(true);
        titleView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        mid.addView(titleView);

        String subText = item.group.isEmpty() ? item.sourceName : item.group;
        if (routeCount > 1) subText = (subText.isEmpty() ? "" : subText + "  ·  ") + routeCount + " 条 IPv4 备援线路";
        TextView subView = label(c, subText, 12, MUTED);
        subView.setSingleLine(true);
        subView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        subView.setPadding(0, dp(c, 3), 0, 0);
        mid.addView(subView);
        card.addView(mid, new LinearLayout.LayoutParams(0, -2, 1));

        // 右侧玻璃胶囊徽标区
        if (ipv4Badge) {
            TextView v4 = label(c, "IPv4", 11, 0xFF7CE8A0);
            v4.setTypeface(null, Typeface.BOLD);
            v4.setBackground(rounded(c, 0x2630D158, 0x5530D158, 1, 999));
            v4.setPadding(dp(c, 9), dp(c, 3), dp(c, 9), dp(c, 3));
            LinearLayout.LayoutParams v4Lp = new LinearLayout.LayoutParams(-2, -2);
            v4Lp.setMargins(dp(c, 6), 0, 0, 0);
            card.addView(v4, v4Lp);
        }
        if (qualityTag != null && !qualityTag.isEmpty()) {
            TextView q = label(c, qualityTag, 11, 0xFFF5F5F7);
            q.setTypeface(null, Typeface.BOLD);
            q.setBackground(glassRect(c, 0x33FFFFFF, 0x1AFFFFFF, 0x44FFFFFF, 1, 999));
            q.setPadding(dp(c, 9), dp(c, 3), dp(c, 9), dp(c, 3));
            LinearLayout.LayoutParams qLp = new LinearLayout.LayoutParams(-2, -2);
            qLp.setMargins(dp(c, 6), 0, 0, 0);
            card.addView(q, qLp);
        }
        if (failed) {
            TextView err = label(c, "异常", 11, BAD);
            err.setTypeface(null, Typeface.BOLD);
            err.setBackground(rounded(c, 0x26FF453A, 0, 0, 999));
            err.setPadding(dp(c, 8), dp(c, 3), dp(c, 8), dp(c, 3));
            LinearLayout.LayoutParams eLp = new LinearLayout.LayoutParams(-2, -2);
            eLp.setMargins(dp(c, 6), 0, 0, 0);
            card.addView(err, eLp);
        } else if (latencyMs > 0) {
            TextView ms = label(c, latencyMs + " ms", 11, latencyMs < 800 ? 0xFF7CE8A0 : WARN);
            ms.setTypeface(null, Typeface.BOLD);
            ms.setBackground(rounded(c, 0x22FFFFFF, 0x33FFFFFF, 1, 999));
            ms.setPadding(dp(c, 9), dp(c, 3), dp(c, 9), dp(c, 3));
            LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(-2, -2);
            mLp.setMargins(dp(c, 6), 0, 0, 0);
            card.addView(ms, mLp);
        }
        return card;
    }

    static ColorStateList cardText(){
        return new ColorStateList(
                new int[][]{{android.R.attr.state_selected},{android.R.attr.state_focused},{-android.R.attr.state_selected,-android.R.attr.state_focused}},
                new int[]{ACCENT_LIGHT,ACCENT_LIGHT,MUTED});
    }

    /** Apple TV / tvOS 丝滑弹性聚焦动效：聚焦轻微上浮 + 弹性回弹放大 + 立体浮层阴影，失焦柔和回落。 */
    static void scale(View v,float value){
        focusLift(v, value > 1.001f, value);
    }

    static void focusLift(View v, boolean focused, float targetScale){
        if(v==null)return;
        float toScale=focused?targetScale:1f;
        float toY=focused?-dp(v.getContext(),3):0f;
        float toZ=focused?dp(v.getContext(),12):0f;
        if(Math.abs(v.getScaleX()-toScale)<0.002f&&Math.abs(v.getTranslationY()-toY)<0.5f)return;
        v.animate().cancel();
        if(focused){
            v.animate()
             .scaleX(toScale).scaleY(toScale)
             .translationY(toY)
             .setDuration(220)
             .setInterpolator(new android.view.animation.OvershootInterpolator(1.5f))
             .start();
        }else{
            v.animate()
             .scaleX(1f).scaleY(1f)
             .translationY(0f)
             .setDuration(160)
             .setInterpolator(new android.view.animation.DecelerateInterpolator(2.0f))
             .start();
        }
        if(Build.VERSION.SDK_INT>=21){
            v.animate().translationZ(toZ);
        }
    }

    static void fade(View v,float to,int duration,Runnable end){
        android.animation.ValueAnimator animator=android.animation.ValueAnimator.ofFloat(v.getAlpha(),to);
        animator.setDuration(duration);
        animator.addUpdateListener(a->{Object value=a.getAnimatedValue();if(value==null)return;float f=(Float)value;if(v.isShown()||f==to)v.setAlpha(f);});
        animator.addListener(new android.animation.AnimatorListenerAdapter(){
            @Override public void onAnimationEnd(android.animation.Animator animation){if(end!=null)end.run();}
        });
        animator.start();
    }

    static void rebindPoster(Context c,View card,Catalog.Item item,Runnable click){
        if(!(card instanceof LinearLayout))return;
        LinearLayout root=(LinearLayout)card;
        if(root.getChildCount()<1||!(root.getChildAt(0) instanceof FrameLayout))return;
        FrameLayout art=(FrameLayout)root.getChildAt(0);
        if(art.getChildCount()<3)return;
        if(art.getChildAt(0) instanceof LinearLayout){
            bindMorandiPlaceholder(c,art,(LinearLayout)art.getChildAt(0),item);
        }
        ImageView image=(ImageView)art.getChildAt(1);
        TextView rating=(TextView)art.getChildAt(2);
        card.setContentDescription(item.title);
        card.setOnClickListener(v->click.run());
        String badge=cleanBadge(item.rating,item.year);
        rating.setText(badge);rating.setVisibility(badge.isEmpty()?View.GONE:View.VISIBLE);
        if(!item.poster.isEmpty())Images.load(c,item.poster,image);
        else{image.setTag(null);image.setImageDrawable(null);}
    }

    static String cleanBadge(String rating,String year){
        String r=rating==null?"":rating.trim();
        if(!r.isEmpty()&&!r.equals("0")&&!r.equals("0.0")&&!r.equals("0.00"))return r;
        String y=year==null?"":year.trim();
        return (!y.isEmpty()&&!y.equals("0"))?y:"";
    }
    static void markChip(LinearLayout row,String text){for(int n=0;n<row.getChildCount();n++)if(row.getChildAt(n) instanceof Button){Button b=(Button)row.getChildAt(n);b.setSelected(text.equals(b.getText().toString()));}}
    static EditText input(Context c,String hint){
        EditText e=new EditText(c);
        e.setSingleLine(true);e.setTextSize(16);e.setTextColor(TEXT);e.setHintTextColor(FAINT);e.setHint(hint);
        e.setBackground(rounded(c,CARD,LINE,1,10));e.setPadding(dp(c,14),dp(c,10),dp(c,14),dp(c,10));
        return e;
    }
    static void message(Context c,String text){UiDialog.message((Activity)c,"提示",text);}
    static void toast(Context c,String text){Toast.makeText(c,text,Toast.LENGTH_SHORT).show();}

    /**
     * 统一圆角矩形磨砂玻璃滑动导航栏（媒体库顶栏 / 电视台分类栏 / 电影剧集分类栏共用）：
     *   - 直接在 onDraw(Canvas) 中绘制底层圆角矩形滑块，严格在按钮文字下方渲染，零布局抖动、零文字遮挡、零错位！
     *   - 聚焦时滑块呈纯净磨砂亮白（深炭黑字），失焦后平滑停驻在当前选中项并转为半透毛玻璃选中态（亮白字）。
     */
    static final class SlidingPillBar extends FrameLayout {
        private final LinearLayout tabRow;
        private final java.util.List<Button> tabs = new java.util.ArrayList<>();
        private final android.graphics.Paint pillFillPaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Paint pillStrokePaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF pillRect = new android.graphics.RectF();
        private final int itemHeightPx, textSizeSp, padHPx;
        private final float innerRadiusPx, strokePx;
        private int selectedIndex = 0;
        private float curLeft = -1f, curRight = -1f;
        private boolean barFocused = false;
        private android.animation.ValueAnimator slideAnim;
        private final Runnable syncFocusTask = () -> syncVisuals(true);

        SlidingPillBar(Context c, int itemHeightDp, int textSizeSp, int padHDp, int outerRadiusDp) {
            super(c);
            this.itemHeightPx = dp(c, itemHeightDp);
            this.textSizeSp = textSizeSp;
            this.padHPx = dp(c, padHDp);
            this.innerRadiusPx = dp(c, Math.max(8, outerRadiusDp - 4));
            this.strokePx = Math.max(1f, dp(c, 1));
            setWillNotDraw(false);
            setClipChildren(true);
            setClipToPadding(true);
            setBackground(glassRect(c, 0xCC181C26, 0xB8111520, 0x44FFFFFF, 1, outerRadiusDp));
            int pad = dp(c, 5);
            setPadding(pad, pad, pad, pad);
            if (Build.VERSION.SDK_INT >= 21) setElevation(dp(c, 10));

            pillFillPaint.setStyle(android.graphics.Paint.Style.FILL);
            pillStrokePaint.setStyle(android.graphics.Paint.Style.STROKE);
            pillStrokePaint.setStrokeWidth(strokePx);

            tabRow = new LinearLayout(c);
            tabRow.setOrientation(LinearLayout.HORIZONTAL);
            tabRow.setGravity(Gravity.CENTER_VERTICAL);
            addView(tabRow, new FrameLayout.LayoutParams(-2, itemHeightPx, Gravity.START | Gravity.CENTER_VERTICAL));

            tabRow.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or2, ob) -> {
                if (tabs.isEmpty()) return;
                syncVisuals(false);
            });
        }

        Button addTab(String label, String iconKey, boolean selected, Runnable onClick) {
            final int myIdx = tabs.size();
            Context c = getContext();
            Button nb = new Button(c);
            nb.setAllCaps(false);
            nb.setText(label == null ? "" : label);
            nb.setTextSize(textSizeSp);
            nb.setTypeface(null, Typeface.BOLD);
            nb.setSingleLine(true);
            nb.setMinimumWidth(0);
            nb.setMinWidth(0);
            nb.setMinimumHeight(0);
            nb.setMinHeight(itemHeightPx);
            nb.setGravity(Gravity.CENTER);
            nb.setBackground(null);
            nb.setTextColor(selected ? 0xFFFFFFFF : 0xCCF5F5F7);
            if (iconKey != null && !iconKey.isEmpty()) {
                int icSz = dp(c, textSizeSp + 5);
                NavIcon ic = new NavIcon(iconKey, icSz, selected ? 0xFFFFFFFF : 0xE6F5F5F7);
                ic.setBounds(0, 0, icSz, icSz);
                nb.setCompoundDrawables(ic, null, null, null);
                nb.setTag(ic);
                if (label == null || label.isEmpty()) {
                    nb.setPadding(dp(c, 15), 0, dp(c, 15), 0);
                } else {
                    nb.setCompoundDrawablePadding(dp(c, 7));
                    nb.setPadding(padHPx, 0, padHPx, 0);
                }
            } else {
                nb.setPadding(padHPx, 0, padHPx, 0);
            }
            nb.setId(View.generateViewId());
            focusable(nb, c);
            plain(nb);
            nb.setSelected(selected);
            if (selected) selectedIndex = myIdx;
            nb.setOnFocusChangeListener((v, focused) -> {
                removeCallbacks(syncFocusTask);
                post(syncFocusTask);
            });
            nb.setOnClickListener(v -> {
                selectedIndex = myIdx;
                for (int i = 0; i < tabs.size(); i++) tabs.get(i).setSelected(i == myIdx);
                syncVisuals(true);
                if (onClick != null) onClick.run();
            });
            tabs.add(nb);
            boolean iconOnly = iconKey != null && !iconKey.isEmpty() && (label == null || label.isEmpty());
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(iconOnly ? dp(c, 52) : -2, itemHeightPx);
            lp.setMargins(dp(c, 2), 0, dp(c, 2), 0);
            tabRow.addView(nb, lp);
            return nb;
        }

        void setSelectedIndex(int idx, boolean animate) {
            if (idx < 0 || idx >= tabs.size()) return;
            selectedIndex = idx;
            for (int i = 0; i < tabs.size(); i++) tabs.get(i).setSelected(i == idx);
            syncVisuals(animate);
        }

        void setTabText(int idx, String label) {
            if (idx < 0 || idx >= tabs.size()) return;
            Button b = tabs.get(idx);
            if (!String.valueOf(label).equals(b.getText().toString())) {
                b.setText(label);
                post(() -> syncVisuals(false));
            }
        }

        int getTabCount() { return tabs.size(); }
        Button getTab(int idx) { return (idx >= 0 && idx < tabs.size()) ? tabs.get(idx) : null; }

        private void syncVisuals(boolean animate) {
            if (tabs.isEmpty()) return;
            int focusedIdx = -1;
            for (int i = 0; i < tabs.size(); i++) {
                if (tabs.get(i).isFocused()) { focusedIdx = i; break; }
            }
            boolean nowFocused = focusedIdx >= 0;
            int targetIdx = nowFocused ? focusedIdx : Math.max(0, Math.min(selectedIndex, tabs.size() - 1));
            barFocused = nowFocused;

            // 单一权威文字/图标颜色同步：仅白色聚焦滑块上的那一项用深炭黑字，其余一律亮白/浅灰，绝不出现黑字配黑底或白字配白底！
            for (int i = 0; i < tabs.size(); i++) {
                Button b = tabs.get(i);
                boolean isTarget = (i == targetIdx);
                boolean onWhitePill = nowFocused && isTarget;
                int col = onWhitePill ? ON_WHITE : (isTarget ? 0xFFFFFFFF : 0xB8F5F5F7);
                b.setTextColor(col);
                Object tag = b.getTag();
                if (tag instanceof NavIcon) {
                    ((NavIcon) tag).setColor(col);
                    b.invalidate();
                }
            }

            Button target = tabs.get(targetIdx);
            if (target.getWidth() <= 0) return;
            final float targetLeft = tabRow.getLeft() + target.getLeft();
            final float targetRight = tabRow.getLeft() + target.getRight();

            if (!animate || curLeft < 0f || curRight <= curLeft) {
                if (slideAnim != null) slideAnim.cancel();
                curLeft = targetLeft;
                curRight = targetRight;
                invalidate();
                return;
            }

            final float startL = curLeft;
            final float startR = curRight;
            if (Math.abs(startL - targetLeft) < 1f && Math.abs(startR - targetRight) < 1f) {
                curLeft = targetLeft;
                curRight = targetRight;
                invalidate();
                return;
            }
            if (slideAnim != null) slideAnim.cancel();
            slideAnim = android.animation.ValueAnimator.ofFloat(0f, 1f);
            slideAnim.setDuration(180);
            slideAnim.setInterpolator(new android.view.animation.DecelerateInterpolator(2.2f));
            slideAnim.addUpdateListener(anim -> {
                float f = (Float) anim.getAnimatedValue();
                curLeft = startL + (targetLeft - startL) * f;
                curRight = startR + (targetRight - startR) * f;
                invalidate();
            });
            slideAnim.start();
        }

        @Override protected void onDraw(android.graphics.Canvas canvas) {
            super.onDraw(canvas);
            if (curLeft < 0f || curRight <= curLeft || tabRow.getHeight() <= 0) return;
            float top = tabRow.getTop();
            float bottom = tabRow.getBottom();
            pillRect.set(curLeft, top, curRight, bottom);
            if (barFocused) {
                pillFillPaint.setColor(0xFFFFFFFF);
                canvas.drawRoundRect(pillRect, innerRadiusPx, innerRadiusPx, pillFillPaint);
            } else {
                pillFillPaint.setColor(0x3DFFFFFF);
                canvas.drawRoundRect(pillRect, innerRadiusPx, innerRadiusPx, pillFillPaint);
                pillStrokePaint.setColor(0x66FFFFFF);
                pillRect.inset(strokePx * 0.5f, strokePx * 0.5f);
                canvas.drawRoundRect(pillRect, innerRadiusPx, innerRadiusPx, pillStrokePaint);
            }
        }
    }
}
