# Mac 通过手机飞连手动配置 Clash Verge

适用于 Clash Verge Rev 2.5.x。配置完成后，默认 TCP 流量经过手机代理和手机网络；公司网络访问还需要手机飞连 VPN 已连接。

## 使用局域网订阅（推荐）

新版 App 的「连接指南 → 局域网连接」会在代理启动后显示 `http://手机IP:8080/subscribe`。手机与 Mac 在同一局域网时，将此地址导入 Clash Verge 的订阅，开启 TUN，并通过顶部的规则、全局、直连按钮选择运行模式。

| Clash 原生模式 | 行为 |
|---|---|
| 规则 | 显示「手机飞连」组；按极速规则分流，未匹配流量直连 |
| 全局 | 显示 GLOBAL 组，默认选择「手机飞连」；全部 TCP 连接走手机代理 |
| 直连 | 由 Mac 直接联网，代理页隐藏代理组 |

GLOBAL 是常规订阅中的全局选择组，显示与否由 Clash 当前模式控制。普通组只有一个实际手机节点；自动选择和故障转移组适合多节点订阅。切换原生模式后，新连接使用新模式，已有连接需要重新建立。

端口、DNS 和 TUN 参数由 Clash Verge 软件设置管理。启动代理时生成订阅缓存，点击订阅卡片的更新即可重新下载；极速规则有新版本时，先在手机 App 点击「更新极速规则文件」选择新的规则 YAML，再更新 Clash 订阅。手机 IP 改变时，先重启代理，再修改订阅链接。普通 App 无法稳定读取飞连的规则缓存，因此订阅不自动同步飞连策略。

以下手动配置示例用于将所有默认 TCP 流量交给手机，与极速订阅的分流规则不同。

## 1. 准备手机

打开飞连并连接 VPN，再打开「手机飞连代理」点击「启动代理」。确认页面显示「运行中」。也可以点击页面中的「飞连 VPN」区域打开飞连。

## 2. 选择连接方式

优先使用局域网连接；手机与 Mac 不在同一局域网或无法互通时，可使用 USB 连接。

**局域网（推荐）**：手机与 Mac 连接同一 Wi-Fi，确认 App 显示局域网地址。节点使用该地址中的手机 IP 和端口 `1080`，无需数据线、USB 调试或 adb 转发。下面的示例 IP 是 `100.72.8.148`，请以上方 App 显示的实际 IP 为准；IP 改变后需要更新配置。请在可信网络使用，代理没有账号密码认证。

**USB（备用）**：用数据线连接手机和 Mac，打开手机的 USB 调试，允许这台电脑调试。在 Mac 终端执行：

```bash
adb forward tcp:1080 tcp:1080
```

如果提示找不到 `adb`，先通过 Homebrew 安装：

```bash
brew install android-platform-tools
```

USB 节点使用 `127.0.0.1:1080`。重新插拔数据线、手机或 Mac 重启后，需要重新执行端口转发命令。

## 3. 新建 Clash Verge 本地配置

打开 Clash Verge → **订阅 → 新建**，类型选择 **Local（本地）**，名称填「手机飞连」。保存后，右键这份配置 → **编辑文件**，用下面的完整 YAML 替换文件内容并保存。随后右键这份配置 → **使用**。

App 的「连接指南」也提供完整配置的查看和复制按钮，局域网 / USB 页签分别生成对应节点的配置，默认展示局域网连接。

```yaml
mixed-port: 7897
mode: rule
ipv6: false

proxies:
  - name: Phone-VPN-LAN
    type: socks5
    server: 100.72.8.148
    port: 1080
    udp: false
  - name: Phone-VPN
    type: socks5
    server: 127.0.0.1
    port: 1080
    udp: false

proxy-groups:
  - name: 手机飞连
    type: select
    proxies:
      - Phone-VPN-LAN
      - Phone-VPN
      - DIRECT

rules:
  - MATCH,手机飞连

dns:
  enable: true
  ipv6: false
  enhanced-mode: fake-ip
  nameserver:
    - https://1.1.1.1/dns-query

tun:
  enable: true
  stack: gvisor
  auto-route: true
  auto-detect-interface: true
  dns-hijack:
    - any:53
    - tcp://any:53
```

## 4. 选择节点并开启 TUN

在 Clash Verge 的**代理**页选择**规则**模式，在「手机飞连」组中默认使用局域网节点 `Phone-VPN-LAN`；使用 USB 备用连接时，切换到 `Phone-VPN`。

回到**首页**开启 **TUN 模式**。如果提示服务未安装，先到**设置 → 服务模式**安装并启动，按提示授予 Mac 管理员权限，再开启 TUN。配置文件中的 `tun.enable: true` 不能代替检查界面的 TUN 开关状态。

TUN 开启后，普通应用的 TCP 流量会进入 Clash，系统代理可以保持关闭。`MATCH,手机飞连` 让默认流量走所选节点；应保持规则模式。DNS 使用 `fake-ip` 保留域名供手机代理解析，公司域名由手机网络的解析器处理。

## 5. 验证和结束使用

在 Mac 浏览器打开公司网站，确认能正常访问；请求进行时，手机 App 的活跃连接数应增加。手机需要持续保持飞连已连接、代理运行中；局域网方式还需要两台设备保持在同一网络。

如果公司网站无法访问，先检查手机飞连状态、代理状态、节点选择，以及局域网 IP 或 USB 转发。若 Mac 断网，先关闭 TUN；也可将「手机飞连」组切到 `DIRECT` 临时恢复直连，公司网站仍需要飞连。

停止使用时关闭 TUN，并在「订阅」页切回原来的配置，再停止手机代理。

本工具仅支持 TCP，纯 UDP 应用不可用，支持回退的 QUIC 请求会改用 TCP。默认 TCP 流量经过手机，公网访问也可能消耗手机流量。

参考：[Clash Verge 本地配置](https://www.clashverge.dev/guide/profile.html)、[服务模式](https://www.clashverge.dev/guide/term.html)、[Mihomo SOCKS5](https://wiki.metacubex.one/config/proxies/socks/)、[DNS](https://wiki.metacubex.one/config/dns/)、[TUN](https://wiki.metacubex.one/config/inbound/tun/)。
