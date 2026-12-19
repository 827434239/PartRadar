using System;
using System.Collections;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Reflection;
using System.Security.Cryptography;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;
using System.Threading.Tasks;
using System.Web.Script.Serialization;

namespace PartRadarBridge
{
    internal class LanAddressInfo
    {
        public string name { get; set; }
        public string address { get; set; }
        public int priority { get; set; }
    }

    internal class LogEntry
    {
        public string time { get; set; }
        public string level { get; set; }
        public string message { get; set; }
    }

    internal class RawComponent
    {
        public string primitiveId;
        public string designator;
        public string supplierId;
        public string manufacturerId;
        public string value;
        public string footprint;
        public string layer;
    }

    internal class BomGroup
    {
        public string groupKey { get; set; }
        public string supplierId { get; set; }
        public string manufacturerId { get; set; }
        public string value { get; set; }
        public string footprint { get; set; }
        public int requiredQty { get; set; }
        public List<string> designators { get; set; }
        public List<string> topDesignators { get; set; }
        public List<string> bottomDesignators { get; set; }
    }

    internal class WsClient
    {
        private readonly TcpClient _tcp;
        private readonly NetworkStream _stream;
        private readonly object _writeLock = new object();
        private volatile bool _closed;

        public bool IsClosed { get { return _closed; } }

        public WsClient(TcpClient tcp, NetworkStream stream)
        {
            _tcp = tcp;
            _stream = stream;
        }

        public bool SendText(string text)
        {
            return SendFrame(0x01, Encoding.UTF8.GetBytes(text));
        }

        public bool SendPong(byte[] payload)
        {
            return SendFrame(0x0A, payload ?? new byte[0]);
        }

        public bool SendPing()
        {
            return SendFrame(0x09, new byte[0]);
        }

        private bool SendFrame(byte opcode, byte[] payload)
        {
            if (_closed) return false;
            try
            {
                lock (_writeLock)
                {
                    if (_closed) return false;
                    byte[] header;
                    int len = payload.Length;
                    if (len < 126)
                    {
                        header = new byte[2];
                        header[0] = (byte)(0x80 | opcode);
                        header[1] = (byte)len;
                    }
                    else if (len < 65536)
                    {
                        header = new byte[4];
                        header[0] = (byte)(0x80 | opcode);
                        header[1] = 126;
                        header[2] = (byte)((len >> 8) & 0xFF);
                        header[3] = (byte)(len & 0xFF);
                    }
                    else
                    {
                        header = new byte[10];
                        header[0] = (byte)(0x80 | opcode);
                        header[1] = 127;
                        ulong ulen = (ulong)len;
                        for (int i = 0; i < 8; i++)
                            header[9 - i] = (byte)((ulen >> (i * 8)) & 0xFF);
                    }
                    _stream.Write(header, 0, header.Length);
                    if (len > 0) _stream.Write(payload, 0, len);
                    _stream.Flush();
                    return true;
                }
            }
            catch
            {
                Close();
                return false;
            }
        }

        public void ReadLoop(Action<string> onMessage, Action onClose)
        {
            MemoryStream fragmented = new MemoryStream();
            try
            {
                while (!_closed)
                {
                    byte[] hdr = ReadExact(_stream, 2);
                    if (hdr == null) break;

                    bool fin = (hdr[0] & 0x80) != 0;
                    int opcode = hdr[0] & 0x0F;
                    bool masked = (hdr[1] & 0x80) != 0;
                    long payloadLen = hdr[1] & 0x7F;

                    if (payloadLen == 126)
                    {
                        byte[] ext = ReadExact(_stream, 2);
                        if (ext == null) break;
                        payloadLen = (ext[0] << 8) | ext[1];
                    }
                    else if (payloadLen == 127)
                    {
                        byte[] ext = ReadExact(_stream, 8);
                        if (ext == null) break;
                        payloadLen = 0;
                        for (int i = 0; i < 8; i++) payloadLen = (payloadLen << 8) | ext[i];
                    }

                    byte[] maskKey = null;
                    if (masked)
                    {
                        maskKey = ReadExact(_stream, 4);
                        if (maskKey == null) break;
                    }

                    if (payloadLen > 32 * 1024 * 1024) break;
                    byte[] payload = payloadLen > 0 ? ReadExact(_stream, (int)payloadLen) : new byte[0];
                    if (payload == null) break;

                    if (masked && maskKey != null)
                    {
                        for (int i = 0; i < payload.Length; i++)
                            payload[i] ^= maskKey[i & 3];
                    }

                    if (opcode == 0x08)
                    {
                        break;
                    }
                    else if (opcode == 0x09)
                    {
                        SendPong(payload);
                    }
                    else if (opcode == 0x0A)
                    {
                        // Pong
                    }
                    else if (opcode == 0x01 || opcode == 0x00)
                    {
                        if (payload.Length > 0) fragmented.Write(payload, 0, payload.Length);
                        if (fin)
                        {
                            string text = Encoding.UTF8.GetString(fragmented.ToArray());
                            fragmented.SetLength(0);
                            try { onMessage(text); } catch { }
                        }
                    }
                }
            }
            catch { }
            finally
            {
                Close();
                try { onClose(); } catch { }
            }
        }

        private static byte[] ReadExact(NetworkStream stream, int count)
        {
            byte[] buf = new byte[count];
            int offset = 0;
            while (offset < count)
            {
                int read = stream.Read(buf, offset, count - offset);
                if (read <= 0) return null;
                offset += read;
            }
            return buf;
        }

        public void Close()
        {
            if (_closed) return;
            _closed = true;
            try { _stream.Close(); } catch { }
            try { _tcp.Close(); } catch { }
        }
    }

    internal static class Program
    {
        private const string BridgeVersion = "1.1.0-native";
        private const string WsGuid = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
        private const string EmbeddedPluginName = "lceda-part-radar.eext";

        private static int _port = 18920;
        private static readonly object StateLock = new object();
        private static WsClient _edaClient;
        private static string _edaVersion = "";
        private static string _projectName = "";
        private static string _pcbName = "";
        private static List<RawComponent> _rawComponents = new List<RawComponent>();
        private static List<BomGroup> _groupedBom = new List<BomGroup>();
        private static long _bomUpdatedAt = 0;
        private static Dictionary<string, object> _lastHighlight = null;
        private static readonly List<LogEntry> _logs = new List<LogEntry>();

        private static readonly ConcurrentDictionary<string, TaskCompletionSource<Dictionary<string, object>>> PendingRpcs =
            new ConcurrentDictionary<string, TaskCompletionSource<Dictionary<string, object>>>();

        private static byte[] _embeddedPluginBytes;

        private static JavaScriptSerializer CreateJson()
        {
            var js = new JavaScriptSerializer();
            js.MaxJsonLength = 32 * 1024 * 1024;
            return js;
        }

        public static void Main(string[] args)
        {
            Console.OutputEncoding = Encoding.UTF8;
            try { Console.Title = "PartRadar 立创料盘雷达 - 电脑桥接服务 (免 Node.js 绿色版)"; } catch { }

            bool openBrowser = Environment.GetEnvironmentVariable("PARTRADAR_NO_BROWSER") != "1";
            string envPort = Environment.GetEnvironmentVariable("PARTRADAR_PORT");
            int parsedPort;
            if (!string.IsNullOrEmpty(envPort) && int.TryParse(envPort, out parsedPort)) _port = parsedPort;

            for (int i = 0; i < args.Length; i++)
            {
                if (args[i] == "--no-browser") openBrowser = false;
                if (args[i] == "--port" && i + 1 < args.Length && int.TryParse(args[i + 1], out parsedPort)) _port = parsedPort;
            }

            _embeddedPluginBytes = LoadEmbeddedPlugin();

            TcpListener listener = new TcpListener(IPAddress.Any, _port);
            try
            {
                listener.Start();
            }
            catch (Exception ex)
            {
                Console.WriteLine("[错误] 无法监听端口 " + _port + "（可能已打开另一个 PartRadar-Bridge.exe）：" + ex.Message);
                Console.WriteLine("按回车键退出...");
                try { Console.ReadLine(); } catch { }
                return;
            }

            string lanIp = GetPrimaryLanIp();
            LogEvent("info", "PartRadar 绿色桥接服务已启动（端口 " + _port + "）");
            Console.WriteLine("============================================================");
            Console.WriteLine("  PartRadar 立创料盘雷达 · 绿色独立版 (无需 Node.js)");
            Console.WriteLine("  控制台与配对二维码 : http://127.0.0.1:" + _port + "/");
            Console.WriteLine("  手机局域网访问地址 : http://" + lanIp + ":" + _port);
            Console.WriteLine("  嘉立创EDA插件 WS  : ws://127.0.0.1:" + _port + "/eda");
            Console.WriteLine("  内置嘉立创插件    : " + (_embeddedPluginBytes != null ? ("已内置 (" + _embeddedPluginBytes.Length + " bytes)") : "未内置"));
            Console.WriteLine("============================================================");
            Console.WriteLine("请保持本窗口不要关闭；按 Ctrl+C 可停止服务。");

            if (openBrowser)
            {
                try { Process.Start("http://127.0.0.1:" + _port + "/"); } catch { }
            }

            Timer pingTimer = new Timer(_ =>
            {
                WsClient client;
                lock (StateLock) { client = _edaClient; }
                if (client != null && !client.IsClosed) client.SendPing();
            }, null, 20000, 20000);

            try
            {
                while (true)
                {
                    TcpClient tcp = listener.AcceptTcpClient();
                    ThreadPool.QueueUserWorkItem(_ => HandleTcpClient(tcp));
                }
            }
            finally
            {
                pingTimer.Dispose();
                listener.Stop();
            }
        }

        private static byte[] LoadEmbeddedPlugin()
        {
            try
            {
                Assembly asm = Assembly.GetExecutingAssembly();
                string resName = asm.GetManifestResourceNames()
                    .FirstOrDefault(n => n.EndsWith(EmbeddedPluginName, StringComparison.OrdinalIgnoreCase));
                if (resName != null)
                {
                    using (Stream s = asm.GetManifestResourceStream(resName))
                    using (MemoryStream ms = new MemoryStream())
                    {
                        s.CopyTo(ms);
                        return ms.ToArray();
                    }
                }
            }
            catch { }
            string localPath = Path.Combine(AppDomain.CurrentDomain.BaseDirectory, EmbeddedPluginName);
            if (File.Exists(localPath)) return File.ReadAllBytes(localPath);
            return null;
        }

        private static void LogEvent(string level, string message)
        {
            string now = DateTime.Now.ToString("HH:mm:ss");
            lock (StateLock)
            {
                _logs.Insert(0, new LogEntry { time = now, level = level, message = message });
                if (_logs.Count > 60) _logs.RemoveRange(60, _logs.Count - 60);
            }
            Console.WriteLine("[" + now + "] [" + level.ToUpper().PadRight(5) + "] " + message);
        }

        private static List<LanAddressInfo> GetLanAddresses()
        {
            List<LanAddressInfo> list = new List<LanAddressInfo>();
            try
            {
                foreach (NetworkInterface ni in NetworkInterface.GetAllNetworkInterfaces())
                {
                    if (ni.OperationalStatus != OperationalStatus.Up) continue;
                    if (ni.NetworkInterfaceType == NetworkInterfaceType.Loopback) continue;
                    string lower = (ni.Name + " " + ni.Description).ToLowerInvariant();
                    bool isVirtual = Regex.IsMatch(lower, "vmware|vmnet|virtualbox|vbox|wsl|vethernet|hyper-v|docker|loopback|tailscale|zerotier");

                    IPInterfaceProperties props = ni.GetIPProperties();
                    foreach (UnicastIPAddressInformation addr in props.UnicastAddresses)
                    {
                        if (addr.Address.AddressFamily != AddressFamily.InterNetwork) continue;
                        string ip = addr.Address.ToString();
                        if (ip.StartsWith("127.") || ip.StartsWith("169.254.")) continue;
                        bool isPrivate = ip.StartsWith("192.168.") || ip.StartsWith("10.") ||
                            Regex.IsMatch(ip, @"^172\.(1[6-9]|2\d|3[0-1])\.");
                        list.Add(new LanAddressInfo
                        {
                            name = ni.Name,
                            address = ip,
                            priority = (isVirtual ? 10 : 0) + (isPrivate ? 0 : 5)
                        });
                    }
                }
            }
            catch { }
            list.Sort((a, b) => a.priority.CompareTo(b.priority));
            return list;
        }

        private static string GetPrimaryLanIp()
        {
            List<LanAddressInfo> list = GetLanAddresses();
            return list.Count > 0 ? list[0].address : "127.0.0.1";
        }

        private static void HandleTcpClient(TcpClient tcp)
        {
            NetworkStream stream = null;
            try
            {
                tcp.ReceiveTimeout = 10000;
                tcp.SendTimeout = 10000;
                stream = tcp.GetStream();

                // Read HTTP headers
                MemoryStream headerMs = new MemoryStream();
                byte[] one = new byte[1];
                int matched = 0;
                while (headerMs.Length < 32768)
                {
                    int n = stream.Read(one, 0, 1);
                    if (n <= 0) { tcp.Close(); return; }
                    headerMs.WriteByte(one[0]);
                    byte b = one[0];
                    if ((matched == 0 || matched == 2) && b == '\r') matched++;
                    else if ((matched == 1 || matched == 3) && b == '\n') matched++;
                    else matched = (b == '\r') ? 1 : 0;
                    if (matched == 4) break;
                }

                string headerText = Encoding.ASCII.GetString(headerMs.ToArray());
                string[] lines = headerText.Split(new string[] { "\r\n" }, StringSplitOptions.RemoveEmptyEntries);
                if (lines.Length == 0) { tcp.Close(); return; }

                string[] reqLine = lines[0].Split(' ');
                if (reqLine.Length < 2) { tcp.Close(); return; }
                string method = reqLine[0].ToUpperInvariant();
                string rawUrl = reqLine[1];

                Dictionary<string, string> headers = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
                for (int i = 1; i < lines.Length; i++)
                {
                    int idx = lines[i].IndexOf(':');
                    if (idx > 0)
                    {
                        string k = lines[i].Substring(0, idx).Trim();
                        string v = lines[i].Substring(idx + 1).Trim();
                        headers[k] = v;
                    }
                }

                // WebSocket Upgrade for EasyEDA Pro extension
                string upgradeVal;
                string wsKey;
                if (headers.TryGetValue("Upgrade", out upgradeVal) &&
                    upgradeVal.Equals("websocket", StringComparison.OrdinalIgnoreCase) &&
                    headers.TryGetValue("Sec-WebSocket-Key", out wsKey))
                {
                    tcp.ReceiveTimeout = 0;
                    tcp.SendTimeout = 10000;
                    HandleWebSocketUpgrade(tcp, stream, wsKey, rawUrl);
                    return;
                }

                // Read HTTP request body if Content-Length present
                string bodyText = "";
                string clStr;
                int contentLen;
                if (headers.TryGetValue("Content-Length", out clStr) && int.TryParse(clStr, out contentLen) && contentLen > 0)
                {
                    if (contentLen > 2 * 1024 * 1024)
                    {
                        WriteJson(stream, 413, new Dictionary<string, object> { { "ok", false }, { "error", "Body too large" } });
                        tcp.Close();
                        return;
                    }
                    byte[] bodyBytes = new byte[contentLen];
                    int readTotal = 0;
                    while (readTotal < contentLen)
                    {
                        int r = stream.Read(bodyBytes, readTotal, contentLen - readTotal);
                        if (r <= 0) break;
                        readTotal += r;
                    }
                    bodyText = Encoding.UTF8.GetString(bodyBytes, 0, readTotal);
                }

                HandleHttpRequest(stream, method, rawUrl, bodyText);
                tcp.Close();
            }
            catch
            {
                try { tcp.Close(); } catch { }
            }
        }

        private static void HandleWebSocketUpgrade(TcpClient tcp, NetworkStream stream, string wsKey, string rawUrl)
        {
            string accept;
            using (SHA1 sha1 = SHA1.Create())
            {
                byte[] hash = sha1.ComputeHash(Encoding.ASCII.GetBytes(wsKey.Trim() + WsGuid));
                accept = Convert.ToBase64String(hash);
            }
            string resp =
                "HTTP/1.1 101 Switching Protocols\r\n" +
                "Upgrade: websocket\r\n" +
                "Connection: Upgrade\r\n" +
                "Sec-WebSocket-Accept: " + accept + "\r\n\r\n";
            byte[] respBytes = Encoding.ASCII.GetBytes(resp);
            stream.Write(respBytes, 0, respBytes.Length);
            stream.Flush();

            WsClient newClient = new WsClient(tcp, stream);
            WsClient oldClient;
            lock (StateLock)
            {
                oldClient = _edaClient;
                _edaClient = newClient;
            }
            if (oldClient != null && !oldClient.IsClosed)
            {
                LogEvent("warn", "新的嘉立创EDA连接接入，替换旧连接");
                oldClient.Close();
            }

            LogEvent("info", "嘉立创EDA WebSocket 已建立 (" + rawUrl + ")");

            newClient.ReadLoop(
                HandleEdaMessage,
                () =>
                {
                    bool wasCurrent = false;
                    lock (StateLock)
                    {
                        if (_edaClient == newClient)
                        {
                            _edaClient = null;
                            wasCurrent = true;
                        }
                    }
                    if (wasCurrent) LogEvent("warn", "嘉立创EDA WebSocket 已断开");
                }
            );
        }

        private static void HandleEdaMessage(string rawText)
        {
            Dictionary<string, object> msg;
            try
            {
                msg = CreateJson().Deserialize<Dictionary<string, object>>(rawText);
                if (msg == null) return;
            }
            catch
            {
                LogEvent("warn", "收到无法解析的 EDA JSON 消息");
                return;
            }

            string type = GetStr(msg, "type");
            if (type == "hello")
            {
                List<RawComponent> comps = ParseComponents(msg.ContainsKey("components") ? msg["components"] : null);
                List<BomGroup> grouped = GroupBomComponents(comps);
                lock (StateLock)
                {
                    _edaVersion = GetStr(msg, "edaVersion");
                    _projectName = GetStr(msg, "projectName");
                    if (string.IsNullOrEmpty(_projectName)) _projectName = "当前嘉立创工程";
                    _pcbName = GetStr(msg, "pcbName");
                    _rawComponents = comps;
                    _groupedBom = grouped;
                    _bomUpdatedAt = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
                }
                LogEvent("info", "嘉立创EDA已连接：" + _projectName + (string.IsNullOrEmpty(_pcbName) ? "" : " / " + _pcbName) + "（" + comps.Count + " 颗元件）");
            }
            else if (type == "bom_snapshot")
            {
                List<RawComponent> comps = ParseComponents(msg.ContainsKey("components") ? msg["components"] : null);
                List<BomGroup> grouped = GroupBomComponents(comps);
                string proj, pcb;
                long ts = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
                lock (StateLock)
                {
                    string p = GetStr(msg, "projectName");
                    if (!string.IsNullOrEmpty(p)) _projectName = p;
                    else if (string.IsNullOrEmpty(_projectName)) _projectName = "当前嘉立创工程";
                    string b = GetStr(msg, "pcbName");
                    if (!string.IsNullOrEmpty(b)) _pcbName = b;
                    _rawComponents = comps;
                    _groupedBom = grouped;
                    _bomUpdatedAt = ts;
                    proj = _projectName;
                    pcb = _pcbName;
                }
                LogEvent("info", "已同步工程 BOM：" + grouped.Count + " 种物料，共 " + comps.Count + " 颗元件");
                string reqId = GetStr(msg, "requestId");
                if (!string.IsNullOrEmpty(reqId))
                {
                    ResolveRpc(reqId, new Dictionary<string, object>
                    {
                        { "ok", true },
                        { "projectName", proj },
                        { "pcbName", pcb },
                        { "totalComponents", comps.Count },
                        { "bom", grouped },
                        { "updatedAt", ts }
                    });
                }
            }
            else if (type == "highlight_result")
            {
                int matchedCount = GetInt(msg, "matchedCount");
                string message = GetStr(msg, "message");
                Dictionary<string, object> hl = new Dictionary<string, object>
                {
                    { "time", DateTime.Now.ToString("HH:mm:ss") },
                    { "ok", GetBool(msg, "ok", true) },
                    { "supplierId", GetStr(msg, "supplierId") },
                    { "manufacturerId", GetStr(msg, "manufacturerId") },
                    { "matchedCount", matchedCount },
                    { "designators", GetStrList(msg, "designators") },
                    { "topDesignators", GetStrList(msg, "topDesignators") },
                    { "bottomDesignators", GetStrList(msg, "bottomDesignators") },
                    { "message", message }
                };
                lock (StateLock) { _lastHighlight = hl; }
                LogEvent(matchedCount > 0 ? "info" : "warn", string.IsNullOrEmpty(message) ? ("高亮结果：匹配 " + matchedCount + " 颗") : message);
                string reqId = GetStr(msg, "requestId");
                if (!string.IsNullOrEmpty(reqId)) ResolveRpc(reqId, hl);
            }
            else if (type == "clear_result")
            {
                LogEvent("info", "已清除画布高亮");
                string reqId = GetStr(msg, "requestId");
                if (!string.IsNullOrEmpty(reqId))
                {
                    ResolveRpc(reqId, new Dictionary<string, object> { { "ok", true }, { "message", "已清除高亮" } });
                }
            }
        }

        private static Dictionary<string, object> SendEdaRpcSync(Dictionary<string, object> payload, int timeoutMs)
        {
            WsClient client;
            lock (StateLock) { client = _edaClient; }
            if (client == null || client.IsClosed)
            {
                throw new InvalidOperationException("嘉立创EDA专业版插件尚未连接，请先在嘉立创顶部菜单点击「立创料盘雷达 -> 连接电脑桥接服务」");
            }
            string reqId = Guid.NewGuid().ToString("N").Substring(0, 16);
            payload["requestId"] = reqId;
            TaskCompletionSource<Dictionary<string, object>> tcs = new TaskCompletionSource<Dictionary<string, object>>();
            PendingRpcs[reqId] = tcs;
            try
            {
                if (!client.SendText(CreateJson().Serialize(payload)))
                {
                    throw new InvalidOperationException("向嘉立创EDA发送指令失败，请重新点击连接");
                }
                if (!tcs.Task.Wait(timeoutMs))
                {
                    throw new TimeoutException("等待嘉立创EDA响应超时，请确认已打开 PCB 文档且已勾选「允许外部交互」");
                }
                return tcs.Task.Result;
            }
            finally
            {
                TaskCompletionSource<Dictionary<string, object>> removed;
                PendingRpcs.TryRemove(reqId, out removed);
            }
        }

        private static void ResolveRpc(string reqId, Dictionary<string, object> data)
        {
            TaskCompletionSource<Dictionary<string, object>> tcs;
            if (PendingRpcs.TryRemove(reqId, out tcs))
            {
                tcs.TrySetResult(data);
            }
        }

        private static void HandleHttpRequest(NetworkStream stream, string method, string rawUrl, string bodyText)
        {
            if (method == "OPTIONS")
            {
                WriteResponse(stream, 204, "text/plain", new byte[0], null);
                return;
            }

            string path = rawUrl;
            string query = "";
            int qIdx = rawUrl.IndexOf('?');
            if (qIdx >= 0)
            {
                path = rawUrl.Substring(0, qIdx);
                query = rawUrl.Substring(qIdx + 1);
            }

            try
            {
                if (method == "GET" && path == "/")
                {
                    string selectedIp = GetQueryParam(query, "ip");
                    string html = RenderDashboardHtml(selectedIp);
                    WriteResponse(stream, 200, "text/html; charset=utf-8", Encoding.UTF8.GetBytes(html), null);
                    return;
                }

                if (method == "GET" && path == "/download/" + EmbeddedPluginName)
                {
                    if (_embeddedPluginBytes == null)
                    {
                        WriteJson(stream, 404, new Dictionary<string, object> { { "ok", false }, { "error", "插件未内置" } });
                        return;
                    }
                    WriteResponse(
                        stream,
                        200,
                        "application/octet-stream",
                        _embeddedPluginBytes,
                        "Content-Disposition: attachment; filename=\"" + EmbeddedPluginName + "\"\r\n"
                    );
                    return;
                }

                if (method == "GET" && path == "/api/status")
                {
                    Dictionary<string, object> statusObj;
                    lock (StateLock)
                    {
                        statusObj = new Dictionary<string, object>
                        {
                            { "ok", true },
                            { "bridgeVersion", BridgeVersion },
                            { "hostIp", GetPrimaryLanIp() },
                            { "lanAddresses", GetLanAddresses() },
                            { "port", _port },
                            { "edaConnected", _edaClient != null && !_edaClient.IsClosed },
                            { "edaVersion", _edaVersion },
                            { "projectName", _projectName },
                            { "pcbName", _pcbName },
                            { "componentCount", _rawComponents.Count },
                            { "bomGroupCount", _groupedBom.Count },
                            { "bomUpdatedAt", _bomUpdatedAt },
                            { "lastHighlight", _lastHighlight },
                            { "logs", _logs.ToList() },
                            { "pluginEmbedded", _embeddedPluginBytes != null }
                        };
                    }
                    WriteJson(stream, 200, statusObj);
                    return;
                }

                if (method == "GET" && path == "/api/bom")
                {
                    bool connected;
                    lock (StateLock) { connected = _edaClient != null && !_edaClient.IsClosed; }
                    if (connected)
                    {
                        Dictionary<string, object> res = SendEdaRpcSync(new Dictionary<string, object> { { "type", "request_bom" } }, 5500);
                        WriteJson(stream, 200, res);
                        return;
                    }
                    lock (StateLock)
                    {
                        if (_groupedBom.Count > 0)
                        {
                            WriteJson(stream, 200, new Dictionary<string, object>
                            {
                                { "ok", true },
                                { "cached", true },
                                { "projectName", _projectName },
                                { "pcbName", _pcbName },
                                { "totalComponents", _rawComponents.Count },
                                { "bom", _groupedBom },
                                { "updatedAt", _bomUpdatedAt }
                            });
                            return;
                        }
                    }
                    WriteJson(stream, 503, new Dictionary<string, object>
                    {
                        { "ok", false },
                        { "error", "嘉立创EDA专业版插件未连接，请先在嘉立创点击「立创料盘雷达 -> 连接电脑桥接服务」" }
                    });
                    return;
                }

                if (method == "POST" && path == "/api/highlight")
                {
                    Dictionary<string, object> req = string.IsNullOrWhiteSpace(bodyText)
                        ? new Dictionary<string, object>()
                        : CreateJson().Deserialize<Dictionary<string, object>>(bodyText) ?? new Dictionary<string, object>();

                    string supplierId = GetStr(req, "supplierId").ToUpperInvariant();
                    string manufacturerId = GetStr(req, "manufacturerId");
                    string value = GetStr(req, "value");
                    string footprint = GetStr(req, "footprint");
                    List<string> designators = GetStrList(req, "designators");
                    bool zoom = GetBool(req, "zoom", true);

                    string label = !string.IsNullOrEmpty(supplierId) ? supplierId
                        : !string.IsNullOrEmpty(manufacturerId) ? manufacturerId
                        : designators.Count > 0 ? string.Join(",", designators)
                        : !string.IsNullOrEmpty(value) ? value : "未知物料";
                    LogEvent("info", "收到手机高亮请求：" + label);

                    Dictionary<string, object> res = SendEdaRpcSync(new Dictionary<string, object>
                    {
                        { "type", "highlight" },
                        { "supplierId", supplierId },
                        { "manufacturerId", manufacturerId },
                        { "value", value },
                        { "footprint", footprint },
                        { "designators", designators },
                        { "zoom", zoom }
                    }, 4500);
                    WriteJson(stream, 200, res);
                    return;
                }

                if (method == "POST" && path == "/api/clear-highlight")
                {
                    Dictionary<string, object> res = SendEdaRpcSync(new Dictionary<string, object> { { "type", "clear_highlight" } }, 3000);
                    WriteJson(stream, 200, res);
                    return;
                }

                WriteJson(stream, 404, new Dictionary<string, object> { { "ok", false }, { "error", "Not Found" } });
            }
            catch (Exception ex)
            {
                LogEvent("error", ex.Message);
                WriteJson(stream, 502, new Dictionary<string, object> { { "ok", false }, { "error", ex.Message } });
            }
        }

        private static void WriteJson(NetworkStream stream, int statusCode, object obj)
        {
            string json = CreateJson().Serialize(obj);
            WriteResponse(stream, statusCode, "application/json; charset=utf-8", Encoding.UTF8.GetBytes(json), null);
        }

        private static void WriteResponse(NetworkStream stream, int statusCode, string contentType, byte[] body, string extraHeaders)
        {
            string reason = statusCode == 200 ? "OK" : statusCode == 204 ? "No Content" : statusCode == 404 ? "Not Found" : "Error";
            string header =
                "HTTP/1.1 " + statusCode + " " + reason + "\r\n" +
                "Content-Type: " + contentType + "\r\n" +
                "Content-Length: " + body.Length + "\r\n" +
                "Access-Control-Allow-Origin: *\r\n" +
                "Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n" +
                "Access-Control-Allow-Headers: Content-Type\r\n" +
                "Connection: close\r\n" +
                (extraHeaders ?? "") +
                "\r\n";
            byte[] headerBytes = Encoding.ASCII.GetBytes(header);
            stream.Write(headerBytes, 0, headerBytes.Length);
            if (body.Length > 0) stream.Write(body, 0, body.Length);
            stream.Flush();
        }

        private static string RenderDashboardHtml(string selectedIp)
        {
            List<LanAddressInfo> ips = GetLanAddresses();
            string hostIp = string.IsNullOrWhiteSpace(selectedIp) ? GetPrimaryLanIp() : selectedIp;
            string bridgeUrl = "http://" + hostIp + ":" + _port;
            string pairingPayload = "{\"app\":\"partradar\",\"host\":\"" + bridgeUrl + "\"}";
            string qrSvg = QrSvg.GenerateSvg(pairingPayload, 220);

            StringBuilder ipOptions = new StringBuilder();
            if (ips.Count == 0)
            {
                ipOptions.Append("<option value=\"127.0.0.1\" selected>127.0.0.1 (Local)</option>");
            }
            else
            {
                foreach (LanAddressInfo item in ips)
                {
                    string sel = item.address == hostIp ? " selected" : "";
                    ipOptions.Append("<option value=\"").Append(EscapeHtml(item.address)).Append("\"").Append(sel).Append(">")
                        .Append(EscapeHtml(item.address)).Append(" (").Append(EscapeHtml(item.name)).Append(")</option>");
                }
            }

            string pluginDownloadBtn = _embeddedPluginBytes != null
                ? "<a class=\"dl-btn\" href=\"/download/" + EmbeddedPluginName + "\">📦 一键下载嘉立创EDA插件 (.eext)</a>"
                : "";

            return "<!doctype html>\n" +
                "<html lang=\"zh-CN\"><head><meta charset=\"utf-8\"/><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"/>" +
                "<title>PartRadar 立创料盘雷达 · 绿色桥接控制台</title>" +
                "<style>" +
                ":root{--bg:#0f172a;--card:#1e293b;--border:#334155;--text:#f8fafc;--muted:#94a3b8;--accent:#38bdf8;--ok:#22c55e;--warn:#f59e0b;--err:#ef4444;}" +
                "*{box-sizing:border-box}body{margin:0;font-family:-apple-system,'Microsoft YaHei',sans-serif;background:var(--bg);color:var(--text);padding:24px;}" +
                ".wrap{max-width:980px;margin:0 auto;display:grid;gap:18px;}" +
                ".header{display:flex;justify-content:space-between;align-items:center;flex-wrap:wrap;gap:12px;}" +
                ".title{font-size:22px;font-weight:700;display:flex;align-items:center;gap:10px;}" +
                ".badge{padding:5px 12px;border-radius:999px;font-size:13px;font-weight:600;}" +
                ".badge.ok{background:rgba(34,197,94,0.18);color:#86efac;border:1px solid rgba(34,197,94,0.4);}" +
                ".badge.off{background:rgba(239,68,68,0.18);color:#fca5a5;border:1px solid rgba(239,68,68,0.4);}" +
                ".grid{display:grid;grid-template-columns:310px 1fr;gap:18px;}@media(max-width:780px){.grid{grid-template-columns:1fr;}}" +
                ".card{background:var(--card);border:1px solid var(--border);border-radius:14px;padding:18px;}" +
                ".card h2{margin:0 0 12px;font-size:16px;color:var(--accent);}" +
                ".qr-box{background:#fff;border-radius:12px;padding:12px;display:inline-flex;justify-content:center;}" +
                ".center{text-align:center;}" +
                ".url-pill{margin-top:10px;background:#0b1220;border:1px solid var(--border);border-radius:8px;padding:8px 10px;font-family:Consolas,monospace;font-size:13px;color:#7dd3fc;word-break:break-all;}" +
                "select,input,button{font-family:inherit;font-size:14px;border-radius:8px;border:1px solid var(--border);}" +
                "select,input{background:#0b1220;color:var(--text);padding:8px 10px;}" +
                "button,.dl-btn{background:var(--accent);color:#082f49;font-weight:700;padding:9px 14px;cursor:pointer;border:none;border-radius:8px;text-decoration:none;display:inline-block;font-size:14px;}" +
                ".dl-btn{background:#22c55e;color:#052e16;width:100%;text-align:center;margin-top:10px;}" +
                "button.secondary{background:#334155;color:var(--text);}" +
                ".row{display:flex;gap:8px;align-items:center;flex-wrap:wrap;}" +
                ".kv{display:grid;grid-template-columns:110px 1fr;gap:6px 10px;font-size:14px;}.k{color:var(--muted);}" +
                ".logs{max-height:260px;overflow-y:auto;font-family:Consolas,monospace;font-size:12.5px;background:#0b1220;border-radius:10px;padding:10px;border:1px solid var(--border);}" +
                ".log-item{padding:4px 0;border-bottom:1px dashed rgba(148,163,184,0.15);}.lvl-info{color:#86efac;}.lvl-warn{color:#fde047;}.lvl-error{color:#fca5a5;}" +
                ".tip{font-size:13px;color:var(--muted);line-height:1.6;}" +
                "</style></head><body><div class=\"wrap\">" +
                "<div class=\"header\"><div class=\"title\">📡 PartRadar 立创料盘雷达 · 绿色桥接服务</div>" +
                "<div id=\"edaBadge\" class=\"badge off\">等待嘉立创EDA插件连接...</div></div>" +
                "<div class=\"grid\"><div class=\"card center\"><h2>1. 手机扫码一键配对</h2>" +
                "<div class=\"qr-box\">" + qrSvg + "</div>" +
                "<div class=\"url-pill\">" + EscapeHtml(bridgeUrl) + "</div>" +
                "<div style=\"margin-top:10px;text-align:left;\"><label class=\"tip\">切换本机局域网网卡（需与手机同 Wi-Fi）：</label>" +
                "<select id=\"ipSelect\" style=\"width:100%;margin-top:4px;\" onchange=\"location.href='/?ip='+encodeURIComponent(this.value)\">" + ipOptions + "</select></div>" +
                pluginDownloadBtn +
                "<p class=\"tip\" style=\"margin-top:10px;text-align:left;\">小白提示：点上方绿色按钮即可保存 <b>.eext</b> 插件，在嘉立创EDA专业版「高级 → 扩展管理器 → 导入扩展」导入并勾选「允许外部交互」。</p>" +
                "</div><div style=\"display:grid;gap:18px;\"><div class=\"card\"><h2>2. 嘉立创EDA专业版连接状态</h2>" +
                "<div class=\"kv\"><div class=\"k\">EDA 插件端点</div><div><code>ws://127.0.0.1:" + _port + "/eda</code></div>" +
                "<div class=\"k\">当前工程 / PCB</div><div id=\"projectInfo\">-</div>" +
                "<div class=\"k\">PCB 元件统计</div><div id=\"bomStats\">-</div>" +
                "<div class=\"k\">最近高亮结果</div><div id=\"lastHighlight\">-</div></div>" +
                "<div class=\"row\" style=\"margin-top:14px;\"><input id=\"testCode\" placeholder=\"输入立创编号如 C25804 或位号 R1 测试高亮\" style=\"flex:1;min-width:200px;\"/>" +
                "<button onclick=\"testHighlight()\">测试高亮</button><button class=\"secondary\" onclick=\"refreshBom()\">刷新 BOM</button>" +
                "<button class=\"secondary\" onclick=\"clearHighlight()\">清除高亮</button></div></div>" +
                "<div class=\"card\"><h2>3. 实时联动日志</h2><div id=\"logBox\" class=\"logs\">加载中...</div></div></div></div></div>" +
                "<script>" +
                "async function pollStatus(){try{const r=await fetch('/api/status');const d=await r.json();const b=document.getElementById('edaBadge');" +
                "if(d.edaConnected){b.className='badge ok';b.textContent='已连接嘉立创EDA专业版';}else{b.className='badge off';b.textContent='等待嘉立创EDA插件连接...';}" +
                "document.getElementById('projectInfo').textContent=d.edaConnected?((d.projectName||'当前工程')+(d.pcbName?' / '+d.pcbName:'')):'未连接';" +
                "document.getElementById('bomStats').textContent=d.edaConnected?(d.bomGroupCount+' 种物料 / 共 '+d.componentCount+' 颗元件'):'-';" +
                "if(d.lastHighlight){const lh=d.lastHighlight;document.getElementById('lastHighlight').textContent='['+lh.time+'] '+(lh.message||('匹配 '+lh.matchedCount+' 颗'));}" +
                "document.getElementById('logBox').innerHTML=(d.logs||[]).map(l=>'<div class=\"log-item\"><span class=\"lvl-'+l.level+'\">['+l.time+']</span> '+l.message.replace(/</g,'&lt;')+'</div>').join('')||'<div class=\"tip\">暂无日志</div>';" +
                "}catch(e){}}" +
                "async function testHighlight(){const v=document.getElementById('testCode').value.trim();if(!v)return;const body=/^C\\d+$/i.test(v)?{supplierId:v.toUpperCase(),zoom:true}:/^[A-Za-z]+\\d+$/.test(v)?{designators:[v.toUpperCase()],zoom:true}:{value:v,zoom:true};const r=await fetch('/api/highlight',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(body)});const j=await r.json();if(!j.ok&&j.error)alert(j.error);pollStatus();}" +
                "async function refreshBom(){const r=await fetch('/api/bom');const j=await r.json();if(!j.ok&&j.error)alert(j.error);pollStatus();}" +
                "async function clearHighlight(){await fetch('/api/clear-highlight',{method:'POST'});pollStatus();}" +
                "pollStatus();setInterval(pollStatus,1500);</script></body></html>";
        }

        private static List<RawComponent> ParseComponents(object rawObj)
        {
            List<RawComponent> list = new List<RawComponent>();
            IEnumerable arr = rawObj as IEnumerable;
            if (arr == null) return list;
            foreach (object item in arr)
            {
                Dictionary<string, object> d = item as Dictionary<string, object>;
                if (d == null) continue;
                list.Add(new RawComponent
                {
                    primitiveId = GetStr(d, "primitiveId"),
                    designator = GetStr(d, "designator"),
                    supplierId = GetStr(d, "supplierId").ToUpperInvariant(),
                    manufacturerId = GetStr(d, "manufacturerId"),
                    value = GetStr(d, "value"),
                    footprint = GetStr(d, "footprint"),
                    layer = NormalizeLayer(GetStr(d, "layer"))
                });
            }
            return list;
        }

        private static List<BomGroup> GroupBomComponents(List<RawComponent> comps)
        {
            Dictionary<string, BomGroup> map = new Dictionary<string, BomGroup>();
            foreach (RawComponent c in comps)
            {
                if (string.IsNullOrEmpty(c.designator)) continue;
                string key = !string.IsNullOrEmpty(c.supplierId)
                    ? "LCSC:" + c.supplierId
                    : !string.IsNullOrEmpty(c.manufacturerId)
                        ? "MPN:" + c.manufacturerId.ToUpperInvariant()
                        : "VF:" + (c.value ?? "").ToUpperInvariant() + "|" + (c.footprint ?? "").ToUpperInvariant();

                BomGroup g;
                if (!map.TryGetValue(key, out g))
                {
                    string displayVal = !string.IsNullOrEmpty(c.value) ? c.value
                        : !string.IsNullOrEmpty(c.manufacturerId) ? c.manufacturerId
                        : !string.IsNullOrEmpty(c.supplierId) ? c.supplierId : c.designator;
                    g = new BomGroup
                    {
                        groupKey = key,
                        supplierId = c.supplierId ?? "",
                        manufacturerId = c.manufacturerId ?? "",
                        value = displayVal,
                        footprint = c.footprint ?? "",
                        requiredQty = 0,
                        designators = new List<string>(),
                        topDesignators = new List<string>(),
                        bottomDesignators = new List<string>()
                    };
                    map[key] = g;
                }
                g.requiredQty++;
                g.designators.Add(c.designator);
                if (c.layer == "BOTTOM") g.bottomDesignators.Add(c.designator);
                else g.topDesignators.Add(c.designator);
            }

            Comparison<string> natCmp = NaturalCompare;
            List<BomGroup> list = map.Values.ToList();
            foreach (BomGroup g in list)
            {
                g.designators.Sort(natCmp);
                g.topDesignators.Sort(natCmp);
                g.bottomDesignators.Sort(natCmp);
            }
            list.Sort((a, b) => natCmp(a.designators.FirstOrDefault() ?? "", b.designators.FirstOrDefault() ?? ""));
            return list;
        }

        private static int NaturalCompare(string a, string b)
        {
            Match ma = Regex.Match(a ?? "", @"^([A-Za-z]+)(\d+)$");
            Match mb = Regex.Match(b ?? "", @"^([A-Za-z]+)(\d+)$");
            if (ma.Success && mb.Success)
            {
                int p = string.Compare(ma.Groups[1].Value, mb.Groups[1].Value, StringComparison.OrdinalIgnoreCase);
                if (p != 0) return p;
                return int.Parse(ma.Groups[2].Value).CompareTo(int.Parse(mb.Groups[2].Value));
            }
            return string.Compare(a ?? "", b ?? "", StringComparison.OrdinalIgnoreCase);
        }

        private static string NormalizeLayer(string raw)
        {
            string s = (raw ?? "").ToLowerInvariant();
            if (s == "2" || s.Contains("bot") || s.Contains("底")) return "BOTTOM";
            return "TOP";
        }

        private static string GetStr(Dictionary<string, object> d, string key)
        {
            object v;
            if (d == null || !d.TryGetValue(key, out v) || v == null) return "";
            return v.ToString().Trim();
        }

        private static int GetInt(Dictionary<string, object> d, string key)
        {
            object v;
            if (d == null || !d.TryGetValue(key, out v) || v == null) return 0;
            int n;
            return int.TryParse(v.ToString(), out n) ? n : 0;
        }

        private static bool GetBool(Dictionary<string, object> d, string key, bool fallback)
        {
            object v;
            if (d == null || !d.TryGetValue(key, out v) || v == null) return fallback;
            bool b;
            return bool.TryParse(v.ToString(), out b) ? b : fallback;
        }

        private static List<string> GetStrList(Dictionary<string, object> d, string key)
        {
            List<string> result = new List<string>();
            object v;
            if (d == null || !d.TryGetValue(key, out v) || v == null) return result;
            IEnumerable arr = v as IEnumerable;
            if (arr != null && !(v is string))
            {
                foreach (object item in arr)
                {
                    if (item != null)
                    {
                        string s = item.ToString().Trim();
                        if (!string.IsNullOrEmpty(s)) result.Add(s);
                    }
                }
            }
            return result;
        }

        private static string GetQueryParam(string query, string key)
        {
            if (string.IsNullOrEmpty(query)) return "";
            foreach (string pair in query.Split('&'))
            {
                int idx = pair.IndexOf('=');
                if (idx > 0 && pair.Substring(0, idx) == key)
                {
                    return Uri.UnescapeDataString(pair.Substring(idx + 1));
                }
            }
            return "";
        }

        private static string EscapeHtml(string s)
        {
            return (s ?? "").Replace("&", "&amp;").Replace("<", "&lt;").Replace(">", "&gt;").Replace("\"", "&quot;");
        }
    }
}
