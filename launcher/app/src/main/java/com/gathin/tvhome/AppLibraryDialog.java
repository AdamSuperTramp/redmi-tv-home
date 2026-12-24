package com.gathin.tvhome;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.text.Collator;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Predicate;

/** On-demand installed-app grid picker with calm glass styling and D-pad navigation. */
final class AppLibraryDialog {
    private static final ExecutorService LOADER = Executors.newSingleThreadExecutor();
    private static final Map<String, Known> KNOWN = new HashMap<>();
    private static final String[] MARKET_PACKAGES = new String[]{
            "com.dbappstore.lite",
            "com.dangbeimarket",
            "com.dangbei.market",
            "com.dangbei.tvmarket"
    };

    private static final class Known {
        final long updated;
        final String label;

        Known(long updated, String label) {
            this.updated = updated;
            this.label = label;
        }
    }

    /** Launches the configured third-party TV app market (Dangbei Market). */
    static boolean openMarket(Context context) {
        PackageManager pm = context.getPackageManager();
        for (String pkg : MARKET_PACKAGES) {
            Intent intent = pm.getLeanbackLaunchIntentForPackage(pkg);
            if (intent == null) intent = pm.getLaunchIntentForPackage(pkg);
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
                try {
                    context.startActivity(intent);
                    return true;
                } catch (ActivityNotFoundException | SecurityException ignored) {
                    // Try next candidate package.
                }
            }
        }
        Toast.makeText(context, R.string.redmi_store_missing, Toast.LENGTH_SHORT).show();
        return false;
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String, Drawable> icons = new HashMap<>();
    private final Set<String> iconsLoading = new HashSet<>();
    private final Set<String> tvPackages = new HashSet<>();
    private final Runnable dismissed;
    private boolean closed;
    private final LibraryLoads loads = new LibraryLoads();
    private final Activity activity;
    private final Predicate<String> onHome;
    private final Runnable changed;
    private final LinearLayout panel;
    private final boolean reducedMotion;
    private final boolean selectionMode;
    private final boolean okOpens;
    private final boolean animations;
    private final boolean rtl;
    private final Set<String> excludedApps;
    private TextView instructions;
    private TextView countView;
    private final int storeButtonId = View.generateViewId();
    private int totalApps;
    final PopupWindow popup;
    private final float density;
    private List<ResolveInfo> apps = new ArrayList<>();
    private final Map<String, Boolean> homeState = new HashMap<>();
    private String selectedPackage;
    private int selectedPosition;
    private int lastGridPosition;
    private final Map<String, Long> installTimes = new HashMap<>();
    private final Map<String, String> labels = new HashMap<>();
    private long catalogTime;
    private PopupWindow actionPopup;
    private RecyclerView catalog;
    private Catalog catalogAdapter;
    private final int catalogWidth;
    private final int catalogHeight;
    private final int columns;

    private GradientDrawable surface(int color, int radius, int strokeColor, int strokePx) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(radius));
        if (strokePx > 0) bg.setStroke(strokePx, strokeColor);
        return bg;
    }

    private GradientDrawable panelBackground() {
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xF2222328, 0xF5141519});
        bg.setCornerRadius(dp(26));
        bg.setStroke(dp(1), 0x2EFFFFFF);
        return bg;
    }

    private void resize(int width, int height) {
        popup.setWidth(width);
        popup.setHeight(height);
        if (popup.isShowing()) popup.update(width, height);
    }

    AppLibraryDialog(Activity activity, boolean animations, boolean reducedMotion, boolean selectionMode,
                     boolean okOpens, Predicate<String> onHome, Runnable changed, Runnable dismissed,
                     Set<String> excludedApps) {
        this.activity = activity;
        this.animations = animations;
        this.rtl = activity.getResources().getBoolean(R.bool.rtl_app_grid);
        this.reducedMotion = reducedMotion;
        this.selectionMode = selectionMode;
        this.okOpens = okOpens && !selectionMode;
        this.onHome = onHome;
        this.changed = changed;
        this.dismissed = dismissed;
        this.excludedApps = excludedApps;
        density = activity.getResources().getDisplayMetrics().density;

        panel = new LinearLayout(activity);
        panel.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(panelBackground());
        panel.setClipChildren(false);
        panel.setClipToPadding(false);

        View decor = activity.getWindow().getDecorView();
        int maxW = decor.getWidth() > 0 ? decor.getWidth() - dp(72) : dp(860);
        int maxH = decor.getHeight() > 0 ? decor.getHeight() - dp(64) : dp(460);
        catalogWidth = Math.min(dp(860), Math.max(dp(360), maxW));
        catalogHeight = Math.min(dp(460), Math.max(dp(280), maxH));
        columns = Math.max(3, Math.min(5, (catalogWidth - dp(40)) / dp(156)));

        popup = new PopupWindow(panel, catalogWidth, catalogHeight, true);
        popup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        popup.setOutsideTouchable(true);
        popup.setAnimationStyle(0);
        popup.setOnDismissListener(() -> {
            closed = true;
            dismissActions();
            catalog = null;
            icons.clear();
            dismissed.run();
        });
    }

    void close() {
        dismissActions();
        if (popup.isShowing()) {
            popup.dismiss();
        } else if (!closed) {
            closed = true;
            dismissed.run();
        }
    }

    void show() {
        load(true);
    }

    private void reveal() {
        popup.showAtLocation(activity.getWindow().getDecorView(), Gravity.CENTER, 0, 0);
        View container = panel.getRootView();
        if (container.getLayoutParams() instanceof WindowManager.LayoutParams) {
            WindowManager.LayoutParams params = (WindowManager.LayoutParams) container.getLayoutParams();
            params.flags |= WindowManager.LayoutParams.FLAG_DIM_BEHIND;
            params.dimAmount = 0.68f;
            activity.getWindowManager().updateViewLayout(container, params);
        }
        panel.setAlpha(0f);
        if (!reducedMotion && animations) {
            panel.setScaleX(0.96f);
            panel.setScaleY(0.96f);
            panel.animate().alpha(1f).scaleX(1f).scaleY(1f)
                    .setDuration(200)
                    .setInterpolator(new DecelerateInterpolator(1.6f))
                    .start();
        } else {
            panel.animate().alpha(1f).setDuration(Motion.REDUCED_MS).start();
        }
    }

    void refresh() {
        load(false);
    }

    private void load(boolean reveal) {
        dismissActions();
        int load = loads.start(reveal);
        PackageManager pm = activity.getPackageManager();
        String self = activity.getPackageName();
        LOADER.execute(() -> {
            Map<String, ResolveInfo> unique = new LinkedHashMap<>();
            Set<String> tv = new HashSet<>();
            for (String category : new String[]{Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER}) {
                for (ResolveInfo info : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(category), 0)) {
                    if (info.activityInfo == null || !info.activityInfo.exported
                            || (info.activityInfo.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0) continue;
                    String pkg = info.activityInfo.packageName;
                    if (Intent.CATEGORY_LEANBACK_LAUNCHER.equals(category)) tv.add(pkg);
                    if (!pkg.equals(self) && !LibraryApps.excludedFromCatalog(excludedApps, pkg) && !unique.containsKey(pkg)) {
                        unique.put(pkg, info);
                    }
                }
            }
            Map<String, String> names = new HashMap<>();
            Map<String, Long> installed = new HashMap<>();
            for (Map.Entry<String, ResolveInfo> entry : unique.entrySet()) {
                String pkg = entry.getKey();
                long updated = 0;
                try {
                    PackageInfo info = pm.getPackageInfo(pkg, 0);
                    installed.put(pkg, info.firstInstallTime);
                    updated = info.lastUpdateTime;
                } catch (PackageManager.NameNotFoundException | RuntimeException unavailable) {
                    installed.put(pkg, 0L);
                }
                Known known = KNOWN.get(pkg);
                if (known == null || known.updated != updated) {
                    known = new Known(updated, loadLabel(pm, entry.getValue()));
                    KNOWN.put(pkg, known);
                }
                names.put(pkg, known.label);
            }
            KNOWN.keySet().retainAll(unique.keySet());
            main.post(() -> {
                if (closed || !loads.isLatest(load)) return;
                tvPackages.clear();
                tvPackages.addAll(tv);
                installTimes.clear();
                installTimes.putAll(installed);
                labels.clear();
                labels.putAll(names);
                fill(new ArrayList<>(unique.values()));
                if (loads.takeReveal()) reveal();
            });
        });
    }

    private void fill(List<ResolveInfo> catalogue) {
        totalApps = catalogue.size();
        apps = catalogue;
        homeState.clear();
        for (ResolveInfo app : apps) {
            String pkg = app.activityInfo.packageName;
            homeState.put(pkg, onHome.test(pkg));
        }
        catalogTime = System.currentTimeMillis();
        Collator collator = Collator.getInstance();
        apps.sort((a, b) -> {
            String pa = a.activityInfo.packageName, pb = b.activityInfo.packageName;
            boolean userA = (a.activityInfo.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) == 0;
            boolean userB = (b.activityInfo.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) == 0;
            if (userA != userB) return userA ? -1 : 1;
            return LibraryApps.compareCatalog(isOnHome(pa), label(a), pa,
                    isOnHome(pb), label(b), pb, collator);
        });
        showCatalog();
    }

    private boolean isOnHome(String pkg) {
        Boolean cached = homeState.get(pkg);
        return cached != null ? cached : onHome.test(pkg);
    }

    private int shownCount() {
        int count = 0;
        for (ResolveInfo app : apps) {
            if (isOnHome(app.activityInfo.packageName)) count++;
        }
        return count;
    }

    private void updateCountBadge() {
        if (countView != null) {
            countView.setText(activity.getString(R.string.library_shown_count, shownCount(), totalApps));
        }
    }

    private String label(ResolveInfo app) {
        String pkg = app.activityInfo.packageName;
        String cached = labels.get(pkg);
        if (cached != null) return cached;
        String value = loadLabel(activity.getPackageManager(), app);
        labels.put(pkg, value);
        return value;
    }

    private static String loadLabel(PackageManager pm, ResolveInfo app) {
        String pkg = app.activityInfo.packageName;
        try { return Cards.cleanLabel(String.valueOf(app.loadLabel(pm)), pkg); }
        catch (RuntimeException unavailable) { return pkg; }
    }

    private void bindIcon(ImageView icon, ResolveInfo app) {
        String pkg = app.activityInfo.packageName;
        icon.setTag(pkg);
        Drawable cached = icons.get(pkg);
        icon.setImageDrawable(cached);
        if (cached != null || !iconsLoading.add(pkg)) return;
        PackageManager pm = activity.getPackageManager();
        LOADER.execute(() -> {
            Drawable loaded;
            try { loaded = app.loadIcon(pm); }
            catch (RuntimeException unavailable) { loaded = null; }
            Drawable result = loaded;
            main.post(() -> {
                iconsLoading.remove(pkg);
                if (closed) return;
                Drawable shown = result != null ? result : activity.getDrawable(R.drawable.ic_apps);
                icons.put(pkg, shown);
                if (pkg.equals(icon.getTag())) icon.setImageDrawable(shown);
            });
        });
    }

    private String hint() {
        return activity.getString(R.string.library_hint_toggle);
    }

    private void applyStoreStyle(TextView store, boolean focused) {
        store.setBackground(focused
                ? surface(0xFFFFFFFF, 18, 0xFFFFFFFF, 0)
                : surface(0x1EFFFFFF, 18, 0x2EFFFFFF, Math.max(1, dp(1))));
        store.setTextColor(focused ? 0xFF16161A : 0xF0FFFFFF);
        if (animations && !reducedMotion) {
            store.animate().scaleX(focused ? 1.04f : 1f).scaleY(focused ? 1.04f : 1f).setDuration(140).start();
        }
    }

    private void showCatalog() {
        resize(catalogWidth, catalogHeight);
        panel.removeAllViews();

        // Header
        LinearLayout header = new LinearLayout(activity);
        header.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(24), dp(14), dp(24), dp(10));

        TextView title = text(activity.getString(R.string.app_library), 22, Color.WHITE);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        header.addView(title, new LinearLayout.LayoutParams(-2, -2));

        countView = text(activity.getString(R.string.library_shown_count, shownCount(), totalApps), 12, 0xCCFFFFFF);
        countView.setSingleLine(true);
        countView.setPadding(dp(10), dp(4), dp(10), dp(4));
        countView.setBackground(surface(0x18FFFFFF, 10, 0x22FFFFFF, Math.max(1, dp(1))));
        LinearLayout.LayoutParams countParams = new LinearLayout.LayoutParams(-2, -2);
        countParams.setMarginStart(dp(12));
        header.addView(countView, countParams);

        View spacer = new View(activity);
        header.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        TextView store = text(activity.getString(R.string.redmi_app_store), 14, 0xF0FFFFFF);
        store.setId(storeButtonId);
        store.setGravity(Gravity.CENTER);
        store.setPadding(dp(16), 0, dp(16), 0);
        store.setFocusable(true);
        store.setClickable(true);
        applyStoreStyle(store, false);
        store.setOnFocusChangeListener((v, focused) -> {
            applyStoreStyle(store, focused);
            if (focused && instructions != null) {
                instructions.setText(R.string.redmi_store_open_hint);
            }
        });
        store.setOnClickListener(v -> {
            if (openMarket(activity)) close();
        });
        store.setOnKeyListener((v, key, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (key == KeyEvent.KEYCODE_DPAD_DOWN && catalog != null) {
                focusGridItem(lastGridPosition);
                return true;
            }
            return key == KeyEvent.KEYCODE_DPAD_UP
                    || key == KeyEvent.KEYCODE_DPAD_LEFT
                    || key == KeyEvent.KEYCODE_DPAD_RIGHT;
        });
        header.addView(store, new LinearLayout.LayoutParams(-2, dp(36)));
        panel.addView(header, new LinearLayout.LayoutParams(-1, -2));

        // Subtle divider
        View topDivider = new View(activity);
        topDivider.setBackgroundColor(0x14FFFFFF);
        LinearLayout.LayoutParams divParams = new LinearLayout.LayoutParams(-1, Math.max(1, dp(1)));
        divParams.setMargins(dp(24), 0, dp(24), 0);
        panel.addView(topDivider, divParams);

        // Grid (always includes the trailing download card so Dangbei Market is directly reachable)
        RecyclerView list = new RecyclerView(activity);
        catalog = list;
        catalogAdapter = new Catalog();
        list.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        list.setLayoutManager(new GridLayoutManager(activity, columns));
        list.setItemAnimator(null);
        list.setOverScrollMode(View.OVER_SCROLL_NEVER);
        list.setClipToPadding(false);
        list.setClipChildren(false);
        list.setPadding(dp(18), dp(14), dp(18), dp(14));
        list.setVerticalScrollBarEnabled(false);
        list.setAdapter(catalogAdapter);
        panel.addView(list, new LinearLayout.LayoutParams(-1, 0, 1f));

        // Footer divider + dynamic hint
        View bottomDivider = new View(activity);
        bottomDivider.setBackgroundColor(0x12FFFFFF);
        LinearLayout.LayoutParams bDivParams = new LinearLayout.LayoutParams(-1, Math.max(1, dp(1)));
        bDivParams.setMargins(dp(24), 0, dp(24), 0);
        panel.addView(bottomDivider, bDivParams);

        instructions = text(hint(), 12, 0xA6FFFFFF);
        instructions.setGravity(Gravity.CENTER);
        instructions.setSingleLine(true);
        instructions.setEllipsize(TextUtils.TruncateAt.END);
        instructions.setPadding(dp(24), dp(10), dp(24), dp(12));
        panel.addView(instructions, new LinearLayout.LayoutParams(-1, -2));

        int totalItems = apps.size() + 1;
        int position = Math.max(0, Math.min(selectedPosition, totalItems - 1));
        for (int i = 0; i < apps.size(); i++) {
            if (apps.get(i).activityInfo.packageName.equals(selectedPackage)) {
                position = i;
                break;
            }
        }
        lastGridPosition = position;
        final int target = position;
        list.scrollToPosition(target);
        list.post(() -> {
            if (catalog != list || !popup.isShowing()) return;
            focusGridItem(target);
        });
    }

    private void focusGridItem(int index) {
        if (catalog == null) return;
        int totalItems = apps.size() + 1;
        int safe = Math.max(0, Math.min(index, totalItems - 1));
        RecyclerView.ViewHolder holder = catalog.findViewHolderForAdapterPosition(safe);
        if (holder != null) {
            holder.itemView.requestFocus();
            return;
        }
        catalog.scrollToPosition(safe);
        catalog.post(() -> {
            if (catalog == null || !popup.isShowing()) return;
            RecyclerView.ViewHolder h = catalog.findViewHolderForAdapterPosition(safe);
            if (h != null) h.itemView.requestFocus();
        });
    }

    private void dismissActions() {
        PopupWindow menu = actionPopup;
        actionPopup = null;
        if (menu != null) menu.dismiss();
    }

    private void restoreCardFocus() {
        if (catalog == null || !popup.isShowing()) return;
        catalog.post(() -> {
            if (catalog == null || !popup.isShowing() || actionPopup != null) return;
            focusGridItem(selectedPosition);
        });
    }

    private void toggleHome(ResolveInfo app, int position) {
        String pkg = app.activityInfo.packageName;
        boolean add = !isOnHome(pkg);
        if (!LibraryApps.save(activity, pkg, add)) {
            Toast.makeText(activity, R.string.library_save_failed, Toast.LENGTH_LONG).show();
            return;
        }
        homeState.put(pkg, add);
        selectedPackage = pkg;
        selectedPosition = position;
        lastGridPosition = position;
        dismissActions();
        changed.run();
        updateCountBadge();
        if (catalogAdapter != null && position >= 0 && position < apps.size()) {
            catalogAdapter.notifyItemChanged(position);
        }
        if (instructions != null) instructions.setText(hint());
    }

    private void open(ResolveInfo app) {
        close();
        Intent intent = new Intent(Intent.ACTION_MAIN).setComponent(
                new ComponentName(app.activityInfo.packageName, app.activityInfo.name));
        if (tvPackages.contains(app.activityInfo.packageName)) intent.addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        try { activity.startActivity(intent); }
        catch (ActivityNotFoundException | SecurityException e) {
            Toast.makeText(activity, activity.getString(R.string.cant_open, label(app)), Toast.LENGTH_SHORT).show();
        }
    }

    private void showActions(ResolveInfo app, View anchor) {
        dismissActions();
        selectedPackage = app.activityInfo.packageName;
        String pkg = selectedPackage;
        View menuPanel = activity.getLayoutInflater().inflate(R.layout.popup_inputs, panel, false);
        LinearLayout rows = menuPanel.findViewById(R.id.rows);
        PopupWindow menu = new PopupWindow(menuPanel, dp(220), ViewGroup.LayoutParams.WRAP_CONTENT, true);
        actionPopup = menu;
        menu.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        menu.setOutsideTouchable(true);
        menu.setAnimationStyle(0);
        menu.setElevation(0f);
        menu.setOnDismissListener(() -> {
            if (actionPopup == menu) actionPopup = null;
            restoreCardFocus();
        });
        addAction(rows, R.string.library_open, () -> open(app));
        boolean home = isOnHome(pkg);
        addAction(rows, home ? R.string.library_remove_shortcut : R.string.library_add_home,
                () -> toggleHome(app, selectedPosition));
        Intent info = SystemSettings.appInfo(activity, pkg);
        if (info != null) addAction(rows, R.string.library_app_info, () -> {
            close();
            try { activity.startActivity(info); }
            catch (ActivityNotFoundException | SecurityException e) {
                Toast.makeText(activity, activity.getString(R.string.cant_open, label(app)), Toast.LENGTH_SHORT).show();
            }
        });
        Intent uninstall = SystemSettings.uninstall(activity, pkg);
        if (uninstall != null) addAction(rows, R.string.redmi_uninstall, () -> {
            close();
            try { activity.startActivity(uninstall); }
            catch (ActivityNotFoundException | SecurityException e) {
                Toast.makeText(activity, activity.getString(R.string.cant_open, label(app)), Toast.LENGTH_SHORT).show();
            }
        });
        int menuWidth = dp(220);
        for (int i = 0; i < rows.getChildCount(); i++) {
            TextView title = rows.getChildAt(i).findViewById(R.id.title);
            menuWidth = Math.max(menuWidth, (int) Math.ceil(title.getPaint().measureText(title.getText().toString())) + dp(58));
            title.setEllipsize(TextUtils.TruncateAt.END);
        }
        menuWidth = Math.min(menuWidth, panel.getWidth() - dp(24));
        menu.setWidth(menuWidth);
        menuPanel.measure(View.MeasureSpec.makeMeasureSpec(menuWidth, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED);
        int[] location = new int[2];
        anchor.getLocationOnScreen(location);
        int[] panelLocation = new int[2];
        panel.getLocationOnScreen(panelLocation);
        Rect screen = new Rect(panelLocation[0], panelLocation[1],
                panelLocation[0] + panel.getWidth(), panelLocation[1] + panel.getHeight());
        int x = Math.max(screen.left + dp(12), Math.min(location[0] + anchor.getWidth() - dp(12), screen.right - menuWidth - dp(12)));
        int y = Math.max(screen.top + dp(12), Math.min(location[1] + dp(8), screen.bottom - menuPanel.getMeasuredHeight() - dp(12)));
        menuPanel.setAlpha(0f);
        menuPanel.setPivotY(0f);
        menuPanel.setScaleY(0.92f);
        menuPanel.setTranslationY(-dp(8));
        menu.showAtLocation(activity.getWindow().getDecorView(), Gravity.TOP | Gravity.START, x, y);
        menuPanel.animate().alpha(1f).scaleY(1f).translationY(0f)
                .setDuration(reducedMotion ? Motion.REDUCED_MS : 180)
                .setInterpolator(new DecelerateInterpolator(1.6f)).start();
        rows.getChildAt(0).requestFocus();
    }

    private void addAction(LinearLayout rows, int label, Runnable action) {
        View row = activity.getLayoutInflater().inflate(R.layout.item_input, rows, false);
        ((TextView) row.findViewById(R.id.title)).setText(label);
        row.setFocusableInTouchMode(true);
        row.findViewById(R.id.icon).setVisibility(View.GONE);
        row.findViewById(R.id.dot).setVisibility(View.GONE);
        row.findViewById(R.id.status).setVisibility(View.GONE);
        row.setOnClickListener(v -> action.run());
        rows.addView(row);
        row.setOnKeyListener((v, key, event) -> {
            int index = rows.indexOfChild(v);
            return event.getAction() == KeyEvent.ACTION_DOWN && (key == KeyEvent.KEYCODE_DPAD_LEFT
                    || key == KeyEvent.KEYCODE_DPAD_RIGHT || key == KeyEvent.KEYCODE_DPAD_UP && index == 0
                    || key == KeyEvent.KEYCODE_DPAD_DOWN && index == rows.getChildCount() - 1);
        });
    }

    private TextView text(String value, int size, int color) {
        TextView view = new TextView(activity);
        view.setText(value);
        view.setTextDirection(rtl ? View.TEXT_DIRECTION_RTL : View.TEXT_DIRECTION_FIRST_STRONG);
        view.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setTypeface(UiFont.get(activity, R.string.font_medium));
        view.setLetterSpacing(0.01f);
        view.setIncludeFontPadding(false);
        return view;
    }

    private int dp(int value) { return Math.round(value * density); }

    private void applyCardStyle(View card, boolean home, boolean focused) {
        if (focused) {
            card.setBackground(surface(home ? 0x33FFFFFF : 0x24FFFFFF, 18, 0xEEFFFFFF, Math.max(2, dp(1))));
        } else if (home) {
            card.setBackground(surface(0x1CFFFFFF, 18, 0x2EFFFFFF, Math.max(1, dp(1))));
        } else {
            card.setBackground(surface(0x0AFFFFFF, 18, 0x16FFFFFF, Math.max(1, dp(1))));
        }
        float targetScale = focused ? 1.05f : 1f;
        if (animations && !reducedMotion) {
            card.animate().scaleX(targetScale).scaleY(targetScale)
                    .translationZ(focused ? dp(8) : 0f)
                    .setDuration(focused ? 150 : 120)
                    .setInterpolator(new DecelerateInterpolator(1.5f))
                    .start();
        } else {
            card.setScaleX(targetScale);
            card.setScaleY(targetScale);
            card.setTranslationZ(focused ? dp(8) : 0f);
        }
    }

    private void applyDownloadCardStyle(View card, boolean focused) {
        if (focused) {
            card.setBackground(surface(0x2EFFFFFF, 18, 0xEEFFFFFF, Math.max(2, dp(1))));
        } else {
            GradientDrawable dashed = new GradientDrawable();
            dashed.setColor(0x0CFFFFFF);
            dashed.setCornerRadius(dp(18));
            dashed.setStroke(Math.max(1, dp(1)), 0x52FFFFFF, dp(5), dp(4));
            card.setBackground(dashed);
        }
        float targetScale = focused ? 1.05f : 1f;
        if (animations && !reducedMotion) {
            card.animate().scaleX(targetScale).scaleY(targetScale)
                    .translationZ(focused ? dp(8) : 0f)
                    .setDuration(focused ? 150 : 120)
                    .setInterpolator(new DecelerateInterpolator(1.5f))
                    .start();
        } else {
            card.setScaleX(targetScale);
            card.setScaleY(targetScale);
            card.setTranslationZ(focused ? dp(8) : 0f);
        }
    }

    private final class Catalog extends RecyclerView.Adapter<Row> {
        private static final int TYPE_APP = 0;
        private static final int TYPE_DOWNLOAD = 1;

        @Override public int getItemViewType(int position) {
            return position < apps.size() ? TYPE_APP : TYPE_DOWNLOAD;
        }

        @NonNull @Override public Row onCreateViewHolder(@NonNull ViewGroup parent, int type) {
            FrameLayout card = new FrameLayout(activity);
            RecyclerView.LayoutParams params = new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(136));
            params.setMargins(dp(6), dp(6), dp(6), dp(6));
            card.setLayoutParams(params);
            card.setFocusableInTouchMode(true);
            card.setClickable(true);
            card.setClipChildren(false);
            card.setClipToPadding(false);

            LinearLayout content = new LinearLayout(activity);
            content.setOrientation(LinearLayout.VERTICAL);
            content.setGravity(Gravity.CENTER);
            content.setPadding(dp(10), dp(20), dp(10), dp(10));
            card.addView(content, new FrameLayout.LayoutParams(-1, -1));

            if (type == TYPE_DOWNLOAD) {
                TextView plus = text("＋", 24, 0xF0FFFFFF);
                plus.setId(R.id.icon);
                plus.setGravity(Gravity.CENTER);
                plus.setBackground(surface(0x1EFFFFFF, 26, 0x2EFFFFFF, Math.max(1, dp(1))));
                content.addView(plus, new LinearLayout.LayoutParams(dp(50), dp(50)));

                TextView name = text(activity.getString(R.string.library_download_title), 13, 0xF0FFFFFF);
                name.setId(R.id.title);
                name.setGravity(Gravity.CENTER);
                name.setSingleLine(true);
                LinearLayout.LayoutParams nameParams = new LinearLayout.LayoutParams(-1, -2);
                nameParams.topMargin = dp(10);
                content.addView(name, nameParams);

                TextView sub = text(activity.getString(R.string.library_download_subtitle), 10, 0x99FFFFFF);
                sub.setId(R.id.status);
                sub.setGravity(Gravity.CENTER);
                sub.setSingleLine(true);
                LinearLayout.LayoutParams subParams = new LinearLayout.LayoutParams(-1, -2);
                subParams.topMargin = dp(3);
                content.addView(sub, subParams);
                return new Row(card);
            }

            ImageView icon = new ImageView(activity);
            icon.setId(R.id.icon);
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            content.addView(icon, new LinearLayout.LayoutParams(dp(50), dp(50)));

            TextView name = text("", 13, 0xF0FFFFFF);
            name.setId(R.id.title);
            name.setGravity(Gravity.CENTER);
            name.setMaxLines(1);
            name.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams nameParams = new LinearLayout.LayoutParams(-1, -2);
            nameParams.topMargin = dp(10);
            content.addView(name, nameParams);

            TextView status = text("", 10, 0x99FFFFFF);
            status.setId(R.id.status);
            status.setGravity(Gravity.CENTER);
            status.setSingleLine(true);
            LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(-1, -2);
            statusParams.topMargin = dp(3);
            content.addView(status, statusParams);

            View check = new View(activity);
            check.setId(R.id.dot);
            FrameLayout.LayoutParams badge = new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.TOP | Gravity.END);
            badge.setMargins(0, dp(8), dp(8), 0);
            card.addView(check, badge);
            return new Row(card);
        }

        private void bindGridKeys(View card, RecyclerView.ViewHolder holder) {
            int totalItems = apps.size() + 1;
            card.setOnKeyListener((v, key, event) -> {
                if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
                int index = holder.getBindingAdapterPosition();
                if (index == RecyclerView.NO_POSITION) return false;
                int row = index / columns;
                int col = index % columns;
                int lastRow = (totalItems - 1) / columns;
                if (key == KeyEvent.KEYCODE_DPAD_UP && row == 0) {
                    lastGridPosition = index;
                    View store = panel.findViewById(storeButtonId);
                    if (store != null) store.requestFocus();
                    return true;
                }
                if (key == KeyEvent.KEYCODE_DPAD_DOWN && row == lastRow) {
                    return true;
                }
                if (rtl) {
                    if (key == KeyEvent.KEYCODE_DPAD_RIGHT && col == 0) return true;
                    if (key == KeyEvent.KEYCODE_DPAD_LEFT && (col == columns - 1 || index == totalItems - 1)) return true;
                } else {
                    if (key == KeyEvent.KEYCODE_DPAD_LEFT && col == 0) return true;
                    if (key == KeyEvent.KEYCODE_DPAD_RIGHT && (col == columns - 1 || index == totalItems - 1)) return true;
                }
                return false;
            });
        }

        @Override public void onBindViewHolder(@NonNull Row holder, int position) {
            View card = holder.itemView;
            if (getItemViewType(position) == TYPE_DOWNLOAD) {
                boolean focused = card.hasFocus();
                applyDownloadCardStyle(card, focused);
                card.setOnClickListener(v -> {
                    if (openMarket(activity)) close();
                });
                card.setOnLongClickListener(null);
                card.setOnFocusChangeListener((v, hasFocus) -> {
                    applyDownloadCardStyle(v, hasFocus);
                    if (hasFocus) {
                        int index = holder.getBindingAdapterPosition();
                        if (index != RecyclerView.NO_POSITION) {
                            selectedPosition = index;
                            lastGridPosition = index;
                        }
                        selectedPackage = null;
                        if (instructions != null) instructions.setText(R.string.redmi_store_open_hint);
                    }
                });
                bindGridKeys(card, holder);
                return;
            }

            ResolveInfo app = apps.get(position);
            String pkg = app.activityInfo.packageName;
            ImageView icon = card.findViewById(R.id.icon);
            bindIcon(icon, app);

            TextView name = card.findViewById(R.id.title);
            name.setText(label(app));

            boolean home = isOnHome(pkg);
            boolean focused = card.hasFocus();
            icon.setAlpha(home ? 1f : (focused ? 0.85f : 0.55f));
            name.setTextColor(focused ? Color.WHITE : (home ? 0xF0FFFFFF : 0x99FFFFFF));

            TextView status = card.findViewById(R.id.status);
            status.setText(home ? R.string.library_status_shown : R.string.library_status_hidden);
            status.setTextColor(home ? 0xCC86EFAC : 0x80FFFFFF);
            status.setVisibility(View.VISIBLE);

            View check = card.findViewById(R.id.dot);
            if (home) {
                check.setBackgroundResource(R.drawable.library_check);
            } else {
                check.setBackground(surface(0x20000000, 10, 0x88FFFFFF, Math.max(1, dp(1))));
            }
            check.setVisibility(View.VISIBLE);

            applyCardStyle(card, home, focused);

            card.setOnClickListener(v -> {
                int index = holder.getBindingAdapterPosition();
                if (index != RecyclerView.NO_POSITION) toggleHome(app, index);
            });
            card.setOnLongClickListener(v -> {
                int index = holder.getBindingAdapterPosition();
                if (index != RecyclerView.NO_POSITION) selectedPosition = index;
                showActions(app, v);
                return true;
            });
            card.setOnFocusChangeListener((v, hasFocus) -> {
                boolean nowHome = isOnHome(pkg);
                applyCardStyle(v, nowHome, hasFocus);
                icon.setAlpha(nowHome ? 1f : (hasFocus ? 0.85f : 0.55f));
                name.setTextColor(hasFocus ? Color.WHITE : (nowHome ? 0xF0FFFFFF : 0x99FFFFFF));
                if (hasFocus) {
                    int index = holder.getBindingAdapterPosition();
                    if (index != RecyclerView.NO_POSITION) {
                        selectedPosition = index;
                        lastGridPosition = index;
                    }
                    selectedPackage = pkg;
                    if (instructions != null) instructions.setText(hint());
                }
            });
            bindGridKeys(card, holder);
        }

        @Override public int getItemCount() { return apps.size() + 1; }
    }

    private static final class Row extends RecyclerView.ViewHolder {
        Row(View view) { super(view); }
    }
}
