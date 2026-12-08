using System.ComponentModel;
using System.Drawing.Drawing2D;
using System.Drawing.Text;
using System.Net;
using System.Runtime.InteropServices;

internal sealed class GroupWindow : Form
{
    private enum SessionState { Idle, Connecting, Connected, Stopping }

    private static readonly Color Bg = Color.FromArgb(15, 12, 22);
    private static readonly Color Surface = Color.FromArgb(24, 20, 36);
    private static readonly Color SurfaceHigh = Color.FromArgb(35, 29, 52);
    private static readonly Color Border = Color.FromArgb(43, 36, 64);
    private static readonly Color TextPrimary = Color.FromArgb(242, 238, 250);
    private static readonly Color TextMuted = Color.FromArgb(156, 147, 180);
    private static readonly Color Accent = Color.FromArgb(114, 184, 255);
    private static readonly Color AccentSoft = Color.FromArgb(28, 39, 58);
    private static readonly Color AccentBorder = Color.FromArgb(72, 114, 166);
    private static readonly Color OnAccent = Color.FromArgb(10, 20, 36);
    private static readonly Color Violet = Color.FromArgb(197, 188, 255);
    private static readonly Color VioletSoft = Color.FromArgb(39, 34, 58);
    private static readonly Color Danger = Color.FromArgb(255, 107, 122);
    private static readonly Color DangerSoft = Color.FromArgb(52, 24, 34);
    private static readonly Color DangerBorder = Color.FromArgb(118, 48, 62);

    private readonly StatusBadge statusBadge = new();
    private readonly RoomListControl roomList = new();
    private readonly OutputCard outputCard = new();
    private readonly NoticeBanner noticeBanner = new();
    private readonly PillButton actionButton = new();
    private readonly System.Windows.Forms.Timer discovery = new() { Interval = 3000 };

    private DiscoveredRoom[] rooms = [];
    private IPAddress? selectedHost;
    private CancellationTokenSource? worker;
    private SessionState state = SessionState.Idle;
    private string? virtualEndpointId;
    private bool useVirtualOutput = true;
    private bool discovering;
    private bool initialSearch = true;
    private bool installingDriver;
    private bool closeAfterExit;

    [DllImport("dwmapi.dll")]
    private static extern int DwmSetWindowAttribute(nint hwnd, int attribute, ref int value, int size);

    public GroupWindow()
    {
        Text = "MoonTone Direct";
        Icon = Icon.ExtractAssociatedIcon(Application.ExecutablePath);
        BackColor = Bg;
        ForeColor = TextPrimary;
        Font = new Font("Microsoft YaHei UI", 9.5f, FontStyle.Regular);
        ClientSize = new Size(364, 356);
        AutoScaleMode = AutoScaleMode.Dpi;
        FormBorderStyle = FormBorderStyle.FixedSingle;
        MaximizeBox = false;
        StartPosition = FormStartPosition.CenterScreen;
        DoubleBuffered = true;

        var brand = new Label
        {
            Text = "MOONTONE DIRECT",
            Font = new Font("Segoe UI", 8f, FontStyle.Bold),
            ForeColor = Violet,
            AutoSize = true,
            Location = new Point(22, 18)
        };
        var title = new Label
        {
            Text = "音频组",
            Font = new Font("Microsoft YaHei UI", 16f, FontStyle.Bold),
            ForeColor = TextPrimary,
            AutoSize = true,
            Location = new Point(20, 34)
        };

        statusBadge.Bounds = new Rectangle(252, 32, 90, 26);

        roomList.Bounds = new Rectangle(22, 76, 320, 124);
        roomList.SelectionChanged += host =>
        {
            selectedHost = host;
            UpdateControls();
        };

        outputCard.Bounds = new Rectangle(22, 210, 320, 44);
        outputCard.ModeSelected += useVirtual =>
        {
            if (state != SessionState.Idle || installingDriver) return;
            useVirtualOutput = useVirtual;
            UpdateControls();
        };

        noticeBanner.Bounds = new Rectangle(22, 260, 320, 30);
        noticeBanner.Visible = false;

        actionButton.Bounds = new Rectangle(22, 296, 320, 42);
        actionButton.Click += async (_, _) => await Toggle();

        Controls.AddRange([brand, title, statusBadge, roomList, outputCard, noticeBanner, actionButton]);
        AcceptButton = actionButton;

        discovery.Tick += async (_, _) => await RefreshRooms();
        HandleCreated += (_, _) => ApplyDarkTitleBar();
        Shown += async (_, _) =>
        {
            RefreshVirtualEndpoint();
            UpdateControls();
            discovery.Start();
            await RefreshRooms();
        };
        Activated += (_, _) =>
        {
            if (worker is null && !installingDriver && discovery.Enabled)
            {
                RefreshVirtualEndpoint();
                UpdateControls();
            }
        };
        FormClosed += (_, _) => discovery.Dispose();
    }

    private void ApplyDarkTitleBar()
    {
        if (!IsHandleCreated) return;
        int enabled = 1;
        _ = DwmSetWindowAttribute(Handle, 20, ref enabled, sizeof(int));
        _ = DwmSetWindowAttribute(Handle, 19, ref enabled, sizeof(int));
        int captionColor = (Bg.B << 16) | (Bg.G << 8) | Bg.R;
        _ = DwmSetWindowAttribute(Handle, 35, ref captionColor, sizeof(int));
    }

    private void ShowNotice(string? message, bool isError = true)
    {
        if (string.IsNullOrWhiteSpace(message))
        {
            noticeBanner.Visible = false;
            return;
        }
        noticeBanner.SetMessage(message, isError);
        noticeBanner.Visible = true;
    }

    private void RefreshVirtualEndpoint()
    {
        try
        {
            virtualEndpointId = VirtualAudioDriver.FindRenderEndpoint();
        }
        catch (ExternalException)
        {
            virtualEndpointId = null;
        }
    }

    private void UpdateControls()
    {
        bool busy = state != SessionState.Idle || installingDriver;

        var (badgeText, badgeFg, badgeBg) = state switch
        {
            SessionState.Connected => ("● 已连接", Accent, AccentSoft),
            SessionState.Connecting => ("● 连接中", Violet, VioletSoft),
            SessionState.Stopping => ("● 断开中", Violet, VioletSoft),
            _ => ("● 未连接", TextMuted, SurfaceHigh)
        };
        statusBadge.UpdateState(badgeText, badgeFg, badgeBg);

        roomList.UpdateRooms(rooms, selectedHost, initialSearch, busy);
        outputCard.UpdateState(useVirtualOutput, busy);

        bool canJoin = selectedHost is not null && rooms.Any(r => r.Address.Equals(selectedHost));
        if (installingDriver)
        {
            actionButton.Configure("正在准备虚拟声卡…", TextMuted, SurfaceHigh, Border, false);
            return;
        }
        switch (state)
        {
            case SessionState.Idle:
                actionButton.Configure("加入音频组", OnAccent, Accent, Color.Transparent, canJoin);
                break;
            case SessionState.Connecting:
                actionButton.Configure("取消", TextPrimary, SurfaceHigh, Border, true);
                break;
            case SessionState.Connected:
                actionButton.Configure("退出音频组", Danger, DangerSoft, DangerBorder, true);
                break;
            case SessionState.Stopping:
                actionButton.Configure("正在退出…", TextMuted, SurfaceHigh, Border, false);
                break;
        }
    }

    private async Task RefreshRooms()
    {
        if (worker is not null || discovering) return;
        discovering = true;
        try
        {
            DiscoveredRoom[] found = await Task.Run(() => DiscoveredRoom.Find());
            if (worker is not null || IsDisposed) return;
            initialSearch = false;
            rooms = found;
            if (selectedHost is null || !found.Any(r => r.Address.Equals(selectedHost)))
                selectedHost = found.FirstOrDefault()?.Address;
            UpdateControls();
        }
        catch (Exception e)
        {
            if (!IsDisposed && worker is null)
            {
                initialSearch = false;
                rooms = [];
                selectedHost = null;
                ShowNotice(e.Message, true);
                UpdateControls();
            }
        }
        finally
        {
            discovering = false;
        }
    }

    private async Task Toggle()
    {
        if (installingDriver) return;
        if (worker is not null)
        {
            state = SessionState.Stopping;
            UpdateControls();
            worker.Cancel();
            return;
        }
        DiscoveredRoom? room = rooms.FirstOrDefault(r => r.Address.Equals(selectedHost));
        if (room is null) return;

        string? endpoint = null;
        if (useVirtualOutput)
        {
            RefreshVirtualEndpoint();
            if (virtualEndpointId is null)
            {
                installingDriver = true;
                ShowNotice(null);
                UpdateControls();
                try
                {
                    bool rebootNeeded = await VirtualAudioDriver.InstallSilentAsync();
                    RefreshVirtualEndpoint();
                    if (virtualEndpointId is null)
                    {
                        ShowNotice(rebootNeeded ? "虚拟声卡已安装，重启后生效" : "未检测到虚拟声卡，请重试", !rebootNeeded);
                        return;
                    }
                }
                catch (Win32Exception e) when (e.NativeErrorCode == 1223)
                {
                    ShowNotice(null);
                    return;
                }
                catch (Exception e)
                {
                    ShowNotice(e.Message, true);
                    return;
                }
                finally
                {
                    installingDriver = false;
                    UpdateControls();
                }
            }
            endpoint = virtualEndpointId;
        }

        using var stopping = new CancellationTokenSource();
        worker = stopping;
        state = SessionState.Connecting;
        ShowNotice(null);
        UpdateControls();

        var progress = new Progress<string>(_ =>
        {
            if (state == SessionState.Connecting)
            {
                state = SessionState.Connected;
                UpdateControls();
            }
        });
        try
        {
            await Task.Run(() => Program.Run(room.Address, room.Key, endpoint, stopping.Token, ((IProgress<string>)progress).Report));
        }
        catch (OperationCanceledException) { }
        catch (Exception e)
        {
            ShowNotice(e.Message, true);
        }
        finally
        {
            worker = null;
            state = SessionState.Idle;
            if (closeAfterExit) Close();
            else
            {
                RefreshVirtualEndpoint();
                UpdateControls();
                await RefreshRooms();
            }
        }
    }

    protected override void OnFormClosing(FormClosingEventArgs e)
    {
        if (installingDriver && e.CloseReason == CloseReason.UserClosing) e.Cancel = true;
        if (worker is not null)
        {
            e.Cancel = true;
            closeAfterExit = true;
            state = SessionState.Stopping;
            UpdateControls();
            worker.Cancel();
        }
        base.OnFormClosing(e);
    }

    private static GraphicsPath RoundedRect(RectangleF bounds, float radius)
    {
        var path = new GraphicsPath();
        float d = Math.Min(radius * 2, Math.Min(bounds.Width, bounds.Height));
        if (d <= 0)
        {
            path.AddRectangle(bounds);
            return path;
        }
        path.AddArc(bounds.X, bounds.Y, d, d, 180, 90);
        path.AddArc(bounds.Right - d, bounds.Y, d, d, 270, 90);
        path.AddArc(bounds.Right - d, bounds.Bottom - d, d, d, 0, 90);
        path.AddArc(bounds.X, bounds.Bottom - d, d, d, 90, 90);
        path.CloseFigure();
        return path;
    }

    private sealed class StatusBadge : Control
    {
        private string label = "● 未连接";
        private Color fg = TextMuted;
        private Color bg = SurfaceHigh;

        public StatusBadge()
        {
            SetStyle(ControlStyles.AllPaintingInWmPaint | ControlStyles.OptimizedDoubleBuffer | ControlStyles.UserPaint, true);
            Font = new Font("Microsoft YaHei UI", 8.5f, FontStyle.Bold);
            BackColor = Bg;
        }

        public void UpdateState(string text, Color foreground, Color background)
        {
            label = text;
            fg = foreground;
            bg = background;
            Invalidate();
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            e.Graphics.Clear(Bg);
            e.Graphics.SmoothingMode = SmoothingMode.AntiAlias;
            e.Graphics.TextRenderingHint = TextRenderingHint.ClearTypeGridFit;
            var rect = new RectangleF(0, 0, Width - 1, Height - 1);
            using var path = RoundedRect(rect, Height / 2f);
            using var fill = new SolidBrush(bg);
            e.Graphics.FillPath(fill, path);
            TextRenderer.DrawText(e.Graphics, label, Font, ClientRectangle, fg,
                TextFormatFlags.HorizontalCenter | TextFormatFlags.VerticalCenter | TextFormatFlags.SingleLine);
        }
    }

    private sealed class RoomListControl : Control
    {
        private DiscoveredRoom[] items = [];
        private IPAddress? selected;
        private int hovered = -1;
        private bool searching = true;
        private bool locked;
        private int scrollIndex;

        public event Action<IPAddress>? SelectionChanged;

        public RoomListControl()
        {
            SetStyle(ControlStyles.AllPaintingInWmPaint | ControlStyles.OptimizedDoubleBuffer | ControlStyles.UserPaint, true);
            BackColor = Bg;
            Font = new Font("Microsoft YaHei UI", 9.5f, FontStyle.Bold);
        }

        public void UpdateRooms(DiscoveredRoom[] rooms, IPAddress? current, bool isSearching, bool isLocked)
        {
            items = rooms;
            selected = current;
            searching = isSearching;
            locked = isLocked;
            if (scrollIndex > Math.Max(0, items.Length - 2)) scrollIndex = Math.Max(0, items.Length - 2);
            Cursor = (!locked && items.Length > 0) ? Cursors.Hand : Cursors.Default;
            Invalidate();
        }

        private Rectangle RowRect(int visibleIndex) => new(10, 10 + visibleIndex * 52, Width - 20, 44);

        protected override void OnMouseMove(MouseEventArgs e)
        {
            base.OnMouseMove(e);
            int next = -1;
            if (!locked)
            {
                for (int i = 0; i < Math.Min(2, items.Length - scrollIndex); i++)
                {
                    if (RowRect(i).Contains(e.Location))
                    {
                        next = scrollIndex + i;
                        break;
                    }
                }
            }
            if (next != hovered)
            {
                hovered = next;
                Invalidate();
            }
        }

        protected override void OnMouseLeave(EventArgs e)
        {
            base.OnMouseLeave(e);
            if (hovered != -1)
            {
                hovered = -1;
                Invalidate();
            }
        }

        protected override void OnMouseDown(MouseEventArgs e)
        {
            base.OnMouseDown(e);
            if (locked || e.Button != MouseButtons.Left) return;
            for (int i = 0; i < Math.Min(2, items.Length - scrollIndex); i++)
            {
                if (RowRect(i).Contains(e.Location))
                {
                    var room = items[scrollIndex + i];
                    selected = room.Address;
                    SelectionChanged?.Invoke(room.Address);
                    Invalidate();
                    return;
                }
            }
        }

        protected override void OnMouseWheel(MouseEventArgs e)
        {
            base.OnMouseWheel(e);
            if (items.Length <= 2) return;
            int next = Math.Clamp(scrollIndex + (e.Delta < 0 ? 1 : -1), 0, items.Length - 2);
            if (next != scrollIndex)
            {
                scrollIndex = next;
                Invalidate();
            }
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            e.Graphics.Clear(Bg);
            e.Graphics.SmoothingMode = SmoothingMode.AntiAlias;
            e.Graphics.TextRenderingHint = TextRenderingHint.ClearTypeGridFit;

            var cardRect = new RectangleF(0.5f, 0.5f, Width - 1.5f, Height - 1.5f);
            using var cardPath = RoundedRect(cardRect, 15);
            using var cardFill = new SolidBrush(Surface);
            using var cardBorder = new Pen(Border, 1);
            e.Graphics.FillPath(cardFill, cardPath);
            e.Graphics.DrawPath(cardBorder, cardPath);

            if (items.Length == 0)
            {
                using var emptyFont = new Font("Microsoft YaHei UI", 9.5f);
                TextRenderer.DrawText(e.Graphics, searching ? "搜索中…" : "未发现音频组", emptyFont,
                    ClientRectangle, TextMuted, TextFormatFlags.HorizontalCenter | TextFormatFlags.VerticalCenter);
                return;
            }

            var duplicateNames = items.GroupBy(r => r.Name).Where(g => g.Count() > 1).Select(g => g.Key).ToHashSet();
            using var subFont = new Font("Segoe UI", 8f);
            for (int i = 0; i < Math.Min(2, items.Length - scrollIndex); i++)
            {
                int index = scrollIndex + i;
                var room = items[index];
                bool isSelected = room.Address.Equals(selected);
                bool isHovered = index == hovered && !locked;
                var row = RowRect(i);
                using var rowPath = RoundedRect(row, 11);
                Color fillColor = isSelected ? AccentSoft : isHovered ? SurfaceHigh : Color.FromArgb(29, 24, 44);
                using var rowFill = new SolidBrush(fillColor);
                e.Graphics.FillPath(rowFill, rowPath);
                if (isSelected)
                {
                    using var selBorder = new Pen(AccentBorder, 1);
                    e.Graphics.DrawPath(selBorder, rowPath);
                }

                bool showIp = duplicateNames.Contains(room.Name);
                var textRect = new Rectangle(row.X + 14, showIp ? row.Y + 5 : row.Y, row.Width - 44, showIp ? 20 : row.Height);
                TextRenderer.DrawText(e.Graphics, room.Name, Font, textRect, TextPrimary,
                    TextFormatFlags.Left | (showIp ? TextFormatFlags.Top : TextFormatFlags.VerticalCenter) | TextFormatFlags.EndEllipsis);
                if (showIp)
                {
                    var ipRect = new Rectangle(row.X + 14, row.Y + 24, row.Width - 44, 16);
                    TextRenderer.DrawText(e.Graphics, room.Address.ToString(), subFont, ipRect, TextMuted,
                        TextFormatFlags.Left | TextFormatFlags.Top | TextFormatFlags.EndEllipsis);
                }

                if (isSelected)
                {
                    using var dot = new SolidBrush(Accent);
                    e.Graphics.FillEllipse(dot, row.Right - 22, row.Y + (row.Height - 8) / 2, 8, 8);
                }
            }
        }
    }

    private sealed class OutputCard : Control
    {
        private bool useVirtual = true;
        private bool locked;

        public event Action<bool>? ModeSelected;

        public OutputCard()
        {
            SetStyle(ControlStyles.AllPaintingInWmPaint | ControlStyles.OptimizedDoubleBuffer | ControlStyles.UserPaint, true);
            BackColor = Bg;
            Font = new Font("Microsoft YaHei UI", 8.5f, FontStyle.Bold);
        }

        public void UpdateState(bool virtualSelected, bool isLocked)
        {
            useVirtual = virtualSelected;
            locked = isLocked;
            Cursor = !locked ? Cursors.Hand : Cursors.Default;
            Invalidate();
        }

        protected override void OnMouseDown(MouseEventArgs e)
        {
            base.OnMouseDown(e);
            if (locked || e.Button != MouseButtons.Left) return;
            ModeSelected?.Invoke(e.X < Width / 2);
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            e.Graphics.Clear(Bg);
            e.Graphics.SmoothingMode = SmoothingMode.AntiAlias;
            e.Graphics.TextRenderingHint = TextRenderingHint.ClearTypeGridFit;

            var cardRect = new RectangleF(0.5f, 0.5f, Width - 1.5f, Height - 1.5f);
            using var cardPath = RoundedRect(cardRect, 12);
            using var cardFill = new SolidBrush(Surface);
            using var cardBorder = new Pen(Border, 1);
            e.Graphics.FillPath(cardFill, cardPath);
            e.Graphics.DrawPath(cardBorder, cardPath);

            int half = (Width - 12) / 2;
            var leftRect = new Rectangle(4, 4, half, Height - 8);
            var rightRect = new Rectangle(Width - 4 - half, 4, half, Height - 8);

            var activeRect = useVirtual ? leftRect : rightRect;
            using var activePath = RoundedRect(activeRect, 9);
            using var activeFill = new SolidBrush(SurfaceHigh);
            e.Graphics.FillPath(activeFill, activePath);

            TextRenderer.DrawText(e.Graphics, "仅手机播放", Font, leftRect,
                useVirtual ? TextPrimary : TextMuted, TextFormatFlags.HorizontalCenter | TextFormatFlags.VerticalCenter);
            TextRenderer.DrawText(e.Graphics, "同时外放", Font, rightRect,
                !useVirtual ? TextPrimary : TextMuted, TextFormatFlags.HorizontalCenter | TextFormatFlags.VerticalCenter);
        }
    }

    private sealed class NoticeBanner : Control
    {
        private string message = "";
        private bool error = true;

        public NoticeBanner()
        {
            SetStyle(ControlStyles.AllPaintingInWmPaint | ControlStyles.OptimizedDoubleBuffer | ControlStyles.UserPaint, true);
            BackColor = Bg;
            Font = new Font("Microsoft YaHei UI", 8.5f);
        }

        public void SetMessage(string text, bool isError)
        {
            message = text;
            error = isError;
            Invalidate();
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            e.Graphics.Clear(Bg);
            e.Graphics.SmoothingMode = SmoothingMode.AntiAlias;
            e.Graphics.TextRenderingHint = TextRenderingHint.ClearTypeGridFit;
            var rect = new RectangleF(0, 0, Width - 1, Height - 1);
            using var path = RoundedRect(rect, 10);
            using var fill = new SolidBrush(error ? DangerSoft : VioletSoft);
            e.Graphics.FillPath(fill, path);
            var textRect = new Rectangle(10, 0, Width - 20, Height);
            TextRenderer.DrawText(e.Graphics, message, Font, textRect, error ? Danger : Violet,
                TextFormatFlags.Left | TextFormatFlags.VerticalCenter | TextFormatFlags.EndEllipsis);
        }
    }

    private sealed class PillButton : Button
    {
        private Color fg = OnAccent;
        private Color bg = Accent;
        private Color border = Color.Transparent;
        private bool hovered;

        public PillButton()
        {
            SetStyle(ControlStyles.AllPaintingInWmPaint | ControlStyles.OptimizedDoubleBuffer | ControlStyles.UserPaint, true);
            FlatStyle = FlatStyle.Flat;
            FlatAppearance.BorderSize = 0;
            BackColor = Bg;
            Font = new Font("Microsoft YaHei UI", 10f, FontStyle.Bold);
            Cursor = Cursors.Hand;
        }

        public void Configure(string text, Color foreground, Color background, Color stroke, bool enabled)
        {
            Text = text;
            fg = foreground;
            bg = background;
            border = stroke;
            Enabled = enabled;
            Cursor = enabled ? Cursors.Hand : Cursors.Default;
            Invalidate();
        }

        protected override void OnMouseEnter(EventArgs e)
        {
            base.OnMouseEnter(e);
            hovered = true;
            Invalidate();
        }

        protected override void OnMouseLeave(EventArgs e)
        {
            base.OnMouseLeave(e);
            hovered = false;
            Invalidate();
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            e.Graphics.Clear(Bg);
            e.Graphics.SmoothingMode = SmoothingMode.AntiAlias;
            e.Graphics.TextRenderingHint = TextRenderingHint.ClearTypeGridFit;
            var rect = new RectangleF(0.5f, 0.5f, Width - 1.5f, Height - 1.5f);
            using var path = RoundedRect(rect, 12);
            Color fillColor = !Enabled
                ? Blend(Bg, bg, 0.45f)
                : hovered
                    ? ControlPaint.Light(bg, 0.08f)
                    : bg;
            using var fill = new SolidBrush(fillColor);
            e.Graphics.FillPath(fill, path);
            if (border != Color.Transparent)
            {
                using var pen = new Pen(border, 1);
                e.Graphics.DrawPath(pen, path);
            }
            Color textColor = Enabled ? fg : Blend(fillColor, fg, 0.55f);
            TextRenderer.DrawText(e.Graphics, Text, Font, ClientRectangle, textColor,
                TextFormatFlags.HorizontalCenter | TextFormatFlags.VerticalCenter | TextFormatFlags.SingleLine);
        }

        private static Color Blend(Color background, Color foreground, float alpha) => Color.FromArgb(
            (int)(background.R + (foreground.R - background.R) * alpha),
            (int)(background.G + (foreground.G - background.G) * alpha),
            (int)(background.B + (foreground.B - background.B) * alpha)
        );
    }
}
