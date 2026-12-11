package com.phoneproxy.app;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;

public class MainActivity extends Activity {
    // Neutral shadcn palette, shared by all native controls.
    private static final int BACKGROUND = 0xFFFAFAFA;
    private static final int SURFACE = 0xFFFFFFFF;
    private static final int FOREGROUND = 0xFF18181B;
    private static final int MUTED = 0xFF71717A;
    private static final int BORDER = 0xFFE4E4E7;
    private static final int SOFT = 0xFFF4F4F5;
    private static final int GREEN = 0xFF15803D;
    private static final int AMBER = 0xFF92400E;
    private static final String FEILIAN_PACKAGE = "com.volcengine.corplink";
    private static final int IMPORT_RULES = 101;

    private TextView statusView;
    private TextView vpnView;
    private TextView vpnHint;
    private TextView connView;
    private TextView lanView;
    private TextView errorView;
    private Button toggleBtn;
    private Button lanCopy;
    private Button usbTab;
    private Button lanTab;
    private TextView guideText;
    private TextView guideSetup;
    private TextView guideNode;
    private TextView guideCommand;
    private LinearLayout guideCommandRow;
    private TextView guideConfig;
    private Button guideConfigCopy;
    private LinearLayout subscriptionBlock;
    private TextView subscriptionView;
    private Button subscriptionCopy;
    private String subscriptionAddress;
    private RulesStore rulesStore;
    private String lanHost;
    private String lanAddress;
    private int selectedGuide;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            refreshUi();
            handler.postDelayed(this, 1000);
        }
    };

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        rulesStore = new RulesStore(this);
        getWindow().setStatusBarColor(BACKGROUND);
        getWindow().setNavigationBarColor(BACKGROUND);
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        if (Build.VERSION.SDK_INT >= 29) {
            getWindow().getDecorView().setForceDarkAllowed(false);
            getWindow().setNavigationBarContrastEnforced(false);
        }

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BACKGROUND);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        LinearLayout root = column();
        root.setPadding(dp(20), dp(18), dp(20), dp(12));
        scroll.addView(root, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        buildHeader(root);
        buildStatusCard(root);
        buildAddresses(root);
        buildGuide(root);

        TextView footer = text("锁屏后保持连接 · 运行时耗电略增", 12, MUTED, false);
        footer.setGravity(Gravity.CENTER);
        add(root, footer, 10);

        setContentView(scroll);
        selectGuide(savedInstanceState == null ? 1 : savedInstanceState.getInt("guide", 1));
        refreshUi();
    }

    private void buildHeader(LinearLayout root) {
        LinearLayout header = row();
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.ic_proxy_logo);
        logo.setContentDescription("手机飞连代理");
        header.addView(logo, new LinearLayout.LayoutParams(dp(42), dp(42)));

        LinearLayout titles = column();
        titles.addView(text("手机飞连代理", 21, FOREGROUND, true));
        add(titles, text("让 Mac 通过手机连接飞连", 12, MUTED, false), 4);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        titleLp.leftMargin = dp(12);
        header.addView(titles, titleLp);
        TextView protocol = badge("SOCKS5", MUTED, SURFACE);
        protocol.setBackground(shape(SURFACE, 6, true));
        header.addView(protocol);
        root.addView(header);
    }

    private void buildStatusCard(LinearLayout root) {
        LinearLayout card = card(18);
        add(root, card, 20);
        LinearLayout heading = row();
        weighted(heading, text("代理状态", 15, FOREGROUND, true));
        statusView = badge("", GREEN, 0xFFF0FDF4);
        heading.addView(statusView);
        card.addView(heading);

        LinearLayout metrics = row();
        metrics.setGravity(Gravity.TOP);
        LinearLayout vpn = column();
        vpn.setMinimumHeight(dp(48));
        vpn.setBackground(ripple(0x00000000, 6, false));
        vpn.setFocusable(true);
        vpn.setContentDescription("打开飞连 App");
        vpn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openFeilian(); }
        });
        vpn.addView(text("飞连 VPN  ↗", 12, MUTED, false));
        vpnView = text("", 18, FOREGROUND, true);
        add(vpn, vpnView, 6);
        weighted(metrics, vpn);

        View separator = new View(this);
        separator.setBackgroundColor(BORDER);
        LinearLayout.LayoutParams separatorLp = new LinearLayout.LayoutParams(dp(1), dp(42));
        separatorLp.leftMargin = dp(16);
        separatorLp.rightMargin = dp(20);
        metrics.addView(separator, separatorLp);

        LinearLayout connections = column();
        connections.addView(text("活跃连接", 12, MUTED, false));
        connView = text("0", 21, FOREGROUND, true);
        add(connections, connView, 3);
        weighted(metrics, connections);
        add(card, metrics, 20);

        vpnHint = text("", 12, MUTED, false);
        vpnHint.setLineSpacing(dp(3), 1);
        add(card, vpnHint, 12);

        errorView = text("", 12, 0xFFB91C1C, false);
        errorView.setPadding(dp(10), dp(10), dp(10), dp(10));
        errorView.setBackground(shape(0xFFFEF2F2, 6, false));
        add(card, errorView, 12);

        toggleBtn = button("", FOREGROUND, SURFACE, false);
        toggleBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                toggleBtn.setEnabled(false);
                if (ProxyService.isRunning()) {
                    startService(new Intent(MainActivity.this, ProxyService.class)
                            .setAction(ProxyService.ACTION_STOP));
                } else {
                    startForegroundService(new Intent(MainActivity.this, ProxyService.class)
                            .setAction(ProxyService.ACTION_START));
                }
                handler.postDelayed(new Runnable() {
                    @Override public void run() { refreshUi(); }
                }, 300);
            }
        });
        LinearLayout.LayoutParams buttonLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(46));
        buttonLp.topMargin = dp(16);
        card.addView(toggleBtn, buttonLp);
    }

    private void buildAddresses(LinearLayout root) {
        add(root, sectionTitle("连接地址", "点击右侧复制"), 20);
        LinearLayout addresses = card(0);
        add(root, addresses, 10);
        addAddress(addresses, "usb", "USB · 本机转发", "socks5://127.0.0.1:" + ProxyService.PORT, false);
        View line = new View(this);
        line.setBackgroundColor(BORDER);
        LinearLayout.LayoutParams lineLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        lineLp.leftMargin = dp(16);
        lineLp.rightMargin = dp(16);
        addresses.addView(line, lineLp);
        addAddress(addresses, "wifi", "局域网 · 同一 Wi-Fi", "", true);
    }

    private void addAddress(LinearLayout parent, String symbol, String label,
            final String address, final boolean lan) {
        LinearLayout item = row();
        item.setPadding(dp(16), dp(14), dp(10), dp(14));
        ImageView type = icon(symbol, MUTED, 18);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(18), dp(18));
        iconLp.rightMargin = dp(12);
        item.addView(type, iconLp);
        LinearLayout values = column();
        values.addView(text(label, 12, MUTED, false));
        TextView value = text(address, 12, FOREGROUND, false);
        value.setTypeface(Typeface.MONOSPACE);
        value.setTextIsSelectable(true);
        add(values, value, 6);
        weighted(item, values);
        Button copy = copyButton(lan ? "复制局域网地址" : "复制 USB 地址");
        copy.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                copy(lan ? lanAddress : address, "代理地址已复制");
            }
        });
        item.addView(copy, new LinearLayout.LayoutParams(dp(44), dp(44)));
        if (lan) {
            lanView = value;
            lanCopy = copy;
        }
        parent.addView(item);
    }

    private void buildGuide(LinearLayout root) {
        add(root, sectionTitle("连接指南", "在 Mac 上操作"), 20);
        LinearLayout guide = card(16);
        add(root, guide, 10);
        LinearLayout tabs = row();
        tabs.setPadding(dp(4), dp(4), dp(4), dp(4));
        tabs.setBackground(shape(SOFT, 8, false));
        usbTab = button("USB 连接", SOFT, MUTED, false);
        lanTab = button("局域网连接", SOFT, MUTED, false);
        tabs.addView(usbTab, new LinearLayout.LayoutParams(0, dp(36), 1));
        tabs.addView(lanTab, new LinearLayout.LayoutParams(0, dp(36), 1));
        usbTab.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { selectGuide(0); }
        });
        lanTab.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { selectGuide(1); }
        });
        guide.addView(tabs);

        subscriptionBlock = column();
        subscriptionBlock.addView(text("局域网订阅 · Clash 原生模式切换", 12, MUTED, false));
        addSubscriptionLink(subscriptionBlock);
        add(guide, subscriptionBlock, 14);

        guideText = text("", 13, FOREGROUND, false);
        guideText.setLineSpacing(dp(3), 1);
        add(guide, guideText, 14);

        LinearLayout command = row();
        guideCommandRow = command;
        command.setPadding(dp(12), 0, dp(2), 0);
        command.setBackground(shape(SOFT, 6, false));
        guideCommand = text("", 11, FOREGROUND, false);
        guideCommand.setTypeface(Typeface.MONOSPACE);
        guideCommand.setTextIsSelectable(true);
        weighted(command, guideCommand);
        Button commandCopy = copyButton("复制连接命令");
        commandCopy.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                copy(guideCommand.getText().toString(), "连接命令已复制");
            }
        });
        command.addView(commandCopy, new LinearLayout.LayoutParams(dp(44), dp(44)));
        add(guide, command, 12);

        guideSetup = text("", 13, FOREGROUND, false);
        guideSetup.setLineSpacing(dp(4), 1);
        add(guide, guideSetup, 16);

        LinearLayout config = column();
        config.setPadding(dp(12), 0, dp(4), 0);
        config.setBackground(shape(SOFT, 8, false));
        LinearLayout configHeading = row();
        final Button expand = button("查看订阅配置 ▾", 0x00000000, FOREGROUND, false);
        configHeading.addView(expand, new LinearLayout.LayoutParams(0, dp(44), 1));
        guideConfigCopy = copyButton("复制完整订阅配置");
        guideConfigCopy.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                copy(guideConfig.getText().toString(), "Clash 配置已复制");
            }
        });
        configHeading.addView(guideConfigCopy, new LinearLayout.LayoutParams(dp(44), dp(44)));
        config.addView(configHeading);
        guideConfig = text("", 11, FOREGROUND, false);
        guideConfig.setTypeface(Typeface.MONOSPACE);
        guideConfig.setTextIsSelectable(true);
        guideConfig.setLineSpacing(dp(2), 1);
        guideConfig.setPadding(0, 0, dp(8), dp(12));
        guideConfig.setVisibility(View.GONE);
        config.addView(guideConfig);
        expand.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean show = guideConfig.getVisibility() != View.VISIBLE;
                guideConfig.setVisibility(show ? View.VISIBLE : View.GONE);
                expand.setText(show ? "收起订阅配置 ▴" : "查看订阅配置 ▾");
            }
        });
        add(guide, config, 12);

        guideNode = text("", 13, FOREGROUND, false);
        guideNode.setLineSpacing(dp(4), 1);
        add(guide, guideNode, 16);
        Button importRules = button("更新极速规则文件", SURFACE, FOREGROUND, true);
        importRules.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
                pick.putExtra(Intent.EXTRA_MIME_TYPES, new String[] {
                        "application/yaml", "application/x-yaml", "text/yaml", "text/plain", "application/octet-stream"});
                try { startActivityForResult(pick, IMPORT_RULES); }
                catch (ActivityNotFoundException unavailable) {
                    Toast.makeText(MainActivity.this, "请先安装文件管理器", Toast.LENGTH_SHORT).show();
                }
            }
        });
        LinearLayout.LayoutParams importLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        importLp.topMargin = dp(14);
        guide.addView(importRules, importLp);
        TextView note = text("Clash 规则模式：按飞连极速规则分流。"
                + "Clash 全局模式：在 GLOBAL 组选择手机节点，全部 TCP 连接走手机。"
                + "Clash 直连模式：由 Mac 直接联网。"
                + "极速规则有更新时，可导入新的规则 YAML，再到 Clash 更新订阅。"
                + "手机代理仅支持 TCP。停止使用时关闭 TUN，并按需关闭系统代理。", 12, MUTED, false);
        note.setLineSpacing(dp(3), 1);
        add(guide, note, 14);
    }

    private void addSubscriptionLink(LinearLayout parent) {
        LinearLayout row = row();
        row.setPadding(dp(12), 0, dp(2), 0);
        row.setBackground(shape(SOFT, 6, false));
        TextView address = text("", 11, FOREGROUND, false);
        address.setTypeface(Typeface.MONOSPACE);
        address.setTextIsSelectable(true);
        weighted(row, address);
        Button copy = copyButton("复制局域网订阅地址");
        copy.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { copy(subscriptionAddress, "订阅地址已复制"); }
        });
        row.addView(copy, new LinearLayout.LayoutParams(dp(44), dp(44)));
        add(parent, row, 6);
        subscriptionView = address;
        subscriptionCopy = copy;
    }

    private void selectGuide(int index) {
        selectedGuide = index;
        boolean usb = index == 0;
        usbTab.setSelected(usb);
        lanTab.setSelected(!usb);
        usbTab.setBackground(ripple(usb ? SURFACE : SOFT, 6, usb));
        lanTab.setBackground(ripple(usb ? SOFT : SURFACE, 6, !usb));
        usbTab.setTextColor(usb ? FOREGROUND : MUTED);
        lanTab.setTextColor(usb ? MUTED : FOREGROUND);
        subscriptionBlock.setVisibility(usb ? View.GONE : View.VISIBLE);
        guideText.setText("1. 手机：点击上方「飞连 VPN」打开飞连并连接，"
                + "再返回本 App 点击「启动代理」。\n\n"
                + (usb
                ? "2. 用 USB 数据线连接手机与 Mac，打开手机 USB 调试并允许这台电脑。"
                    + "在 Mac 终端执行下方命令；若未安装 adb，先执行 brew install android-platform-tools。"
                : "2. 手机与 Mac 连接同一 Wi-Fi，确认上方已显示局域网地址。"
                    + "启动代理后，复制本页的 HTTP 订阅地址。"));
        guideText.setLineSpacing(dp(4), 1);
        guideCommandRow.setVisibility(usb ? View.VISIBLE : View.GONE);
        guideCommand.setText("adb forward tcp:1080 tcp:1080");
        guideSetup.setText(usb
                ? "3. Clash Verge → 订阅 → 新建 Local（本地）配置，"
                    + "复制下方完整配置粘贴到编辑文件中，保存并使用。"
                : "3. Clash Verge → 订阅：将上方地址粘贴到订阅链接输入框，"
                    + "点击导入，然后选中使用这份订阅。无需手动编辑 YAML。"
                    + "代理端口和 DNS/TUN 参数沿用软件设置。");
        guideNode.setText("4. Clash Verge → 代理：选择「规则」模式按极速规则分流；"
                + "选择「全局」模式后，在自动显示的 GLOBAL 组中选择「手机飞连」或 "
                + (usb ? "Phone-VPN" : "Phone-VPN-LAN")
                + "；选择「直连」模式则由 Mac 直接联网。"
                + "首页开启「TUN 模式」；如提示服务未安装，先到设置 → 服务模式安装并启动，"
                + "按提示授予管理员权限，再开启 TUN。TUN 开启后，系统代理可保持关闭。\n\n"
                + "5. 在 Mac 访问网站验证：全局或命中极速规则的连接会增加本 App 的活跃连接数；直连由 Mac 自己联网。"
                + (usb ? "重新插拔 USB 或重启后，需要再次执行第 2 步端口转发命令。"
                    : "以后在 Clash 的订阅卡片点击更新即可重新下载；"
                        + "可设置自动更新间隔。手机 IP 改变时，先重启代理，再修改订阅链接。"));
        refreshGuideConfig();
    }

    private void refreshGuideConfig() {
        boolean usb = selectedGuide == 0;
        String host = usb ? "127.0.0.1" : lanHost;
        boolean ready = host != null;
        guideConfigCopy.setEnabled(ready);
        guideConfigCopy.setAlpha(ready ? 1f : 0.35f);
        if (!ready) {
            guideConfig.setText("请先让手机连接 Wi-Fi，获取局域网 IP 后再复制配置。");
            return;
        }
        try {
            guideConfig.setText(rulesStore.config(host));
        } catch (IOException failure) {
            guideConfig.setText("无法读取订阅规则：" + failure.getMessage());
            guideConfigCopy.setEnabled(false);
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != IMPORT_RULES || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        try (InputStream input = getContentResolver().openInputStream(data.getData())) {
            if (input == null) throw new IOException("无法读取文件");
            rulesStore.importRules(input);
            ProxyService.refreshSubscription();
            refreshGuideConfig();
            Toast.makeText(this, "极速规则已更新，请在 Clash 更新订阅", Toast.LENGTH_LONG).show();
        } catch (IOException | SecurityException failure) {
            Toast.makeText(this, "导入失败：" + failure.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    @Override protected void onSaveInstanceState(Bundle outState) {
        outState.putInt("guide", selectedGuide);
        super.onSaveInstanceState(outState);
    }

    @Override protected void onResume() {
        super.onResume();
        handler.removeCallbacks(refresh);
        handler.post(refresh);
    }

    @Override protected void onPause() {
        super.onPause();
        handler.removeCallbacksAndMessages(null);
    }

    private void refreshUi() {
        boolean running = ProxyService.isRunning();
        statusView.setText(running ? "● 运行中" : "○ 已停止");
        statusView.setTextColor(running ? GREEN : MUTED);
        statusView.setBackground(shape(running ? 0xFFF0FDF4 : SOFT, 6, false));
        toggleBtn.setText(running ? "停止代理" : "启动代理");
        toggleBtn.setEnabled(true);
        connView.setText(String.valueOf(ProxyService.activeConnections()));
        String ip = wifiIp();
        boolean addressChanged = ip == null ? lanHost != null : !ip.equals(lanHost);
        lanHost = ip;
        if (addressChanged && selectedGuide == 1) refreshGuideConfig();
        lanAddress = ip == null ? null : "socks5://" + ip + ":" + ProxyService.PORT;
        String addressText = lanAddress == null ? "连接 Wi-Fi 后显示地址" : lanAddress;
        if (!addressText.contentEquals(lanView.getText())) lanView.setText(addressText);
        lanView.setTextColor(lanAddress == null ? MUTED : FOREGROUND);
        lanCopy.setEnabled(lanAddress != null);
        lanCopy.setAlpha(lanAddress == null ? 0.35f : 1f);
        boolean subscriptionReady = lanHost != null && ProxyService.isSubscriptionRunning()
                && lanHost.equals(ProxyService.subscriptionHost());
        subscriptionAddress = subscriptionReady
                ? "http://" + lanHost + ":" + ProxyService.SUBSCRIPTION_PORT + "/subscribe" : null;
        String subscriptionText = subscriptionAddress != null ? subscriptionAddress
                : lanHost == null ? "连接 Wi-Fi 后显示订阅地址"
                : ProxyService.isSubscriptionRunning() ? "请重启代理，生成当前 IP 的订阅"
                : "启动代理后显示订阅地址";
        if (!subscriptionText.contentEquals(subscriptionView.getText())) subscriptionView.setText(subscriptionText);
        subscriptionView.setTextColor(subscriptionReady ? FOREGROUND : MUTED);
        subscriptionCopy.setEnabled(subscriptionReady);
        subscriptionCopy.setAlpha(subscriptionReady ? 1f : 0.35f);
        String error = ProxyService.lastError;
        errorView.setVisibility(error == null ? View.GONE : View.VISIBLE);
        errorView.setText(error == null ? "" : error);
        refreshVpn();
    }

    private void refreshVpn() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            Network vpn = findVpnNetwork(cm);
            if (vpn == null) {
                vpnView.setText("未连接");
                vpnView.setTextColor(AMBER);
                vpnHint.setText("访问公司网络前，请先在手机上连接飞连。");
                return;
            }
            LinkProperties lp = cm.getLinkProperties(vpn);
            StringBuilder dns = new StringBuilder();
            if (lp != null && lp.getDnsServers() != null) {
                for (InetAddress address : lp.getDnsServers()) {
                    if (dns.length() > 0) dns.append(", ");
                    dns.append(address.getHostAddress());
                }
            }
            vpnView.setText("已连接");
            vpnView.setTextColor(GREEN);
            vpnHint.setText(dns.length() > 0 ? "DNS · " + dns : "出站连接通过手机默认网络转发。");
        } catch (Throwable ignored) {
            vpnView.setText("检测失败");
            vpnView.setTextColor(AMBER);
            vpnHint.setText("暂时无法读取 VPN 状态，请检查手机网络。");
        }
    }

    private String wifiIp() {
        return NetworkAddress.lanIpv4();
    }

    private Network findVpnNetwork(ConnectivityManager cm) {
        Network active = cm.getActiveNetwork();
        NetworkCapabilities ac = active == null ? null : cm.getNetworkCapabilities(active);
        if (ac != null && ac.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return active;
        for (Network network : cm.getAllNetworks()) {
            NetworkCapabilities capabilities = cm.getNetworkCapabilities(network);
            if (capabilities != null && capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                return network;
            }
        }
        return null;
    }

    private void openFeilian() {
        Intent launch = getPackageManager().getLaunchIntentForPackage(FEILIAN_PACKAGE);
        if (launch == null) {
            Toast.makeText(this, "未找到飞连，请先安装飞连 App", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            startActivity(launch);
        } catch (ActivityNotFoundException | SecurityException ignored) {
            Toast.makeText(this, "无法打开飞连，请手动打开飞连 App", Toast.LENGTH_SHORT).show();
        }
    }

    private void copy(String value, String message) {
        if (value == null || value.isEmpty()) return;
        ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        clipboard.setPrimaryClip(ClipData.newPlainText("手机飞连代理", value));
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout row() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.HORIZONTAL);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    private LinearLayout card(int padding) {
        LinearLayout layout = column();
        layout.setPadding(dp(padding), dp(padding), dp(padding), dp(padding));
        layout.setBackground(shape(SURFACE, 12, true));
        return layout;
    }

    private LinearLayout sectionTitle(String title, String hint) {
        LinearLayout layout = row();
        weighted(layout, text(title, 14, FOREGROUND, true));
        layout.addView(text(hint, 11, MUTED, false));
        return layout;
    }

    private TextView text(String value, float size, int color, boolean medium) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setIncludeFontPadding(false);
        view.setTypeface(Typeface.create(medium ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        return view;
    }

    private TextView badge(String value, int color, int background) {
        TextView view = text(value, 11, color, true);
        view.setGravity(Gravity.CENTER);
        view.setPadding(dp(9), dp(5), dp(9), dp(5));
        view.setBackground(shape(background, 6, false));
        return view;
    }

    private Button button(String value, int background, int foreground, boolean border) {
        Button view = new Button(this);
        view.setText(value);
        view.setTextSize(13);
        view.setTextColor(foreground);
        view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        view.setAllCaps(false);
        view.setIncludeFontPadding(false);
        view.setMinHeight(0);
        view.setMinimumHeight(0);
        view.setMinWidth(0);
        view.setMinimumWidth(0);
        view.setPadding(dp(10), 0, dp(10), 0);
        view.setStateListAnimator(null);
        view.setBackground(ripple(background, 8, border));
        return view;
    }

    private Button copyButton(String description) {
        Button view = button("", SURFACE, MUTED, false);
        view.setContentDescription(description);
        view.setBackground(ripple(0x00000000, 6, false));
        view.setPadding(dp(13), dp(13), dp(13), dp(13));
        IconDrawable drawable = new IconDrawable("copy", MUTED);
        drawable.setBounds(0, 0, dp(18), dp(18));
        view.setCompoundDrawables(drawable, null, null, null);
        return view;
    }

    private ImageView icon(String symbol, int color, int size) {
        ImageView view = new ImageView(this);
        view.setImageDrawable(new IconDrawable(symbol, color));
        view.setLayoutParams(new LinearLayout.LayoutParams(dp(size), dp(size)));
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return view;
    }

    private GradientDrawable shape(int color, int radius, boolean border) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radius));
        if (border) drawable.setStroke(dp(1), BORDER);
        return drawable;
    }

    private Drawable ripple(int color, int radius, boolean border) {
        return new RippleDrawable(ColorStateList.valueOf(
                color == FOREGROUND ? 0x33FFFFFF : 0x14000000),
                shape(color, radius, border), shape(SURFACE, radius, false));
    }

    private void add(LinearLayout parent, View child, int topMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(topMargin);
        parent.addView(child, lp);
    }

    private void weighted(LinearLayout parent, View child) {
        parent.addView(child, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
    }

    private static final class IconDrawable extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final String symbol;

        IconDrawable(String symbol, int color) {
            this.symbol = symbol;
            paint.setColor(color);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.7f);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
        }

        @Override public void draw(Canvas canvas) {
            canvas.save();
            canvas.translate(getBounds().left, getBounds().top);
            canvas.scale(getBounds().width() / 24f, getBounds().height() / 24f);
            if ("phone".equals(symbol)) {
                canvas.drawRoundRect(6, 2, 18, 22, 2, 2, paint);
                canvas.drawLine(10, 18, 14, 18, paint);
                canvas.drawLine(10, 5, 14, 5, paint);
            } else if ("copy".equals(symbol)) {
                canvas.drawRoundRect(8, 8, 21, 21, 2, 2, paint);
                Path path = new Path();
                path.moveTo(16, 5);
                path.lineTo(16, 3);
                path.lineTo(3, 3);
                path.lineTo(3, 16);
                path.lineTo(5, 16);
                canvas.drawPath(path, paint);
            } else if ("wifi".equals(symbol)) {
                canvas.drawArc(1, 3, 23, 25, 225, 90, false, paint);
                canvas.drawArc(5, 8, 19, 22, 225, 90, false, paint);
                canvas.drawArc(9, 13, 15, 19, 225, 90, false, paint);
                canvas.drawPoint(12, 19, paint);
            } else if ("usb".equals(symbol)) {
                canvas.drawLine(12, 3, 12, 18, paint);
                canvas.drawLine(9, 6, 12, 3, paint);
                canvas.drawLine(12, 3, 15, 6, paint);
                Path path = new Path();
                path.moveTo(12, 15);
                path.lineTo(6, 11);
                path.lineTo(6, 8);
                path.moveTo(12, 12);
                path.lineTo(18, 9);
                path.lineTo(18, 6);
                canvas.drawPath(path, paint);
                canvas.drawCircle(12, 20, 2, paint);
                canvas.drawCircle(6, 7, 1, paint);
                canvas.drawRect(16.5f, 3, 19.5f, 6, paint);
            }
            canvas.restore();
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); invalidateSelf(); }
        @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
