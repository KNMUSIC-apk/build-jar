# SpeedSMP

Plugin Paper 1.21.x (Java 21, Maven) cho server survival SMP: nung nhanh, pha thuốc nhanh, nhân đôi quặng, chặt cả cây, đào cả mạch quặng, enchant dễ. Toggle theo từng người chơi và global, lưu SQLite.

## Trạng thái build
**Chưa có file JAR.** Môi trường tạo mã không tải được `repo.papermc.io` và Maven Central, nên không có `paper-api` để biên dịch. Mã nguồn đã qua:
- kiểm tra cú pháp toàn bộ 32 file Java (không còn lỗi cú pháp; lỗi còn lại là ký hiệu Bukkit chưa được phân giải);
- kiểm tra tĩnh (cổng chất lượng của skill): không SQL ghép chuỗi, không `System.out`, mọi permission/config/message key đều khớp file khai báo;
- kiểm thử đơn vị phần thuần logic (`Flood`, 6 trường hợp, đều đạt).

Chưa chạy trên server thật. Chưa kiểm chứng các API dưới đây với jar paper-api:
- `FurnaceStartSmeltEvent.setTotalCookTime(int)`
- `BrewingStartEvent.setTotalBrewTime(int)` (đặc tả ghi `setBrewingTime`, tên này có thể không tồn tại)
- `EnchantmentOffer.setCost(int)`, `PrepareItemEnchantEvent.getOffers()`
- `Enchantment.FORTUNE`, `SILK_TOUCH`, `UNBREAKING`
- `Inventory.getLocation()`, `Block.getDrops(ItemStack, Entity)`, `Block.breakNaturally(ItemStack)`
- `registrar().register(node, description, aliases)` (aliases `/smpboost`, `/speed`)
- `PlaceholderExpansion` (cần PlaceholderAPI; chỉ được nạp khi plugin đó đang chạy)

## Đã sửa theo báo cáo QA
- F1 (lá rụng bỏ qua claim): đã sửa, lá kiểm tra claim như khối gỗ.
- F2 (gỗ đặt tay chỉ trong bộ nhớ): đã sửa, lưu trong SQLite.
- F4 (một tick làm hết cả cây): đã sửa, chia nhỏ theo tick.
- F5 (lỗi ghi toggle bị nuốt): đã sửa, ghi log cảnh báo.
- F8 (menu bỏ qua quyền khi bấm): đã sửa, kiểm tra quyền trước khi đổi.
- F9 (cache toggle không bao giờ giải phóng, ghi sau khi đóng DB): đã sửa, có `unload` khi thoát và cờ tắt trước khi đóng DB.
- F10 (`/speed` cố định): đã sửa, đưa vào config.
- F7 (mã GUI không dùng): đã xóa `ChatUI`, `ConfirmMenu`, `PagedMenu`.
- **Chưa xử lý:** F3 (tên API chưa kiểm chứng, cần jar paper-api) và F6 (công thức cấp enchant 30/18 cần quyết định thiết kế).

## Build (trên máy có mạng)
```
mvn -B clean package
```
JAR nằm ở `target/SpeedSMP-1.0.0.jar`. Bỏ vào `plugins/`, khởi động lại server.

## Lệnh
| Lệnh | Quyền |
|---|---|
| `/speedsmp` | speedsmp.use |
| `/speedsmp toggle <tính năng>` | speedsmp.toggle |
| `/speedsmp toggles` (GUI) | speedsmp.use |
| `/speedsmp admin toggle <tính năng> <on/off>` | speedsmp.admin |
| `/speedsmp reload` | speedsmp.admin |
| `/speedsmp info [player]` | speedsmp.admin |

Tính năng: `smelt`, `brew`, `doubledrop`, `treefell`, `veinminer`, `enchant`.

## Khác với đặc tả (cần biết)
- **Enchant:** plugin chỉ đặt chi phí mỗi lựa chọn thành 5 cấp kinh nghiệm. Bukkit không cho đặt cấp enchant, nên "5 kệ = cấp 30", "3 kệ = max 18", `max-bookshelves`, `levels-per-shelf`, `min-level-without-shelf` và chi phí lapis không được triển khai. Các khóa đó đã bỏ khỏi config.yml để không có cài đặt giả.
- **Khóa config đã bỏ:** `general.*`, `smelting.fuel-consumption` (vanilla là mặc định), `ore-doubling.double-xp` (XP không nhân), `enchanting.max-bookshelves`, `levels-per-shelf`, `min-level-without-shelf`, `lapis-cost-vanilla`, `veinminer.same-type-only` (luôn cùng loại). bStats không có.
- **Nung và pha thuốc theo người chơi:** sự kiện không có người chơi. Plugin ghi nhớ người mở lò/giá gần nhất; toggle của người đó được áp dụng. Không ai mở thì dùng `toggles.default-enabled`.
- **Veinminer:** kích hoạt khi phá quặng, không cần lén (theo đặc tả, không có khóa kích hoạt riêng).
- **Treefell `activation`:** `ALWAYS` mọi lúc; `SNEAK` khi đang lén; `STAND` khi không lén (cách hiểu của tôi, đặc tả không định nghĩa).
- **Gỗ người chơi đặt:** lưu trong `data.db` (bảng `placed_logs`), còn qua khi khởi động lại. Khi đang nạp danh sách từ đĩa, plugin không chặt cây nào. Gỗ bị nổ hoặc cháy thì được xóa khỏi danh sách.
- **Chặt cây và đào mạch chia nhỏ theo tick:** 8 khối gỗ hoặc quặng mỗi tick, 100 lá mỗi tick. Lá rụng cũng hỏi claim; lá trong vùng bị chặn được giữ nguyên. Người chơi thoát giữa chừng thì dừng.
- **Tên phụ lệnh:** khóa `command-aliases` trong config.yml (mặc định `smpboost`, `speed`). Đổi xong phải khởi động lại. `/speed` có thể trùng EssentialsX; khi đó đổi tên khác trong config.
- **Claim:** plugin phát `BlockBreakEvent` giả cho từng khối trước khi phá; WorldGuard, GriefPrevention và các plugin tương tự sẽ tự hủy sự kiện. Không có tích hợp riêng.
- **Chặt cây:** phạm vi tìm kiếm cố định 10 khối ngang và 32 khối dọc (không có khóa config).

## Cấu trúc
- `config/` cấu hình, tính năng, tin nhắn (module `messages`, `config`)
- `storage/` SQLite (module `database`)
- `service/` toggle, quy tắc bật/tắt, chặt cây, đào mạch, nhân đôi quặng, phá từng khối
- `listener/` sự kiện khối, nung, pha thuốc, enchant, người chơi
- `command/` lệnh Brigadier
- `gui/` menu toggle (module GUI)
- `hook/` placeholder PlaceholderAPI
