# SpeedSMP

Nguồn: đặc tả "Tạo plugin SpeedSMP" do người dùng cung cấp. Mục này chỉ tóm tắt những gì mã nguồn thực hiện.

## Commands (one per row, arguments in <>)
| Command | Permission | Behaviour and errors |
|---|---|---|
| `/speedsmp` | speedsmp.use | Hiện trạng thái tính năng của bạn và công tắc global. Console chỉ thấy công tắc global. |
| `/speedsmp toggle <feature>` | speedsmp.toggle | Bật/tắt một tính năng cho chính người chơi. Tính năng không hợp lệ: báo lỗi. Console: báo "chỉ dành cho người chơi". |
| `/speedsmp toggles` | speedsmp.use | Mở GUI 27 ô. Ô không có quyền hiện barrier, không đổi được. |
| `/speedsmp admin toggle <feature> <on/off>` | speedsmp.admin | Đặt công tắc global, ghi vào config.yml, áp dụng ngay. Trạng thái sai: báo lỗi. |
| `/speedsmp reload` | speedsmp.admin | Đọc lại config.yml và messages.yml. |
| `/speedsmp info [player]` | speedsmp.admin | Xem công tắc global và toggle của người chơi, kể cả khi đang offline. Người chơi chưa từng vào server: báo không tìm thấy. |

Alias: `/smpboost`, `/speed`. Feature names: `smelt`, `brew`, `doubledrop`, `treefell`, `veinminer`, `enchant`.

## Features (plain lines; not yet tested on a server)
- Nung: lò nung, lò xông khói và lò luyện kim nung 1 vật phẩm mỗi giây (20 tick) bằng FurnaceStartSmeltEvent. Nhiên liệu vẫn theo vanilla.
- Pha thuốc: giá pha thuốc còn 10 tick (0,5 giây) bằng BrewingStartEvent.
- Nhân đôi quặng: sau khi vanilla tính Fortune, roll 25% + 10% mỗi cấp Fortune. Thành công thì thêm một bản sao vật phẩm rơi. Silk Touch không nhân đôi. XP không nhân.
- Chặt cả cây: chỉ khi có cầm rìu, khối gỗ thuộc cây có lá tự nhiên (lá không persistent), gốc nằm trên đất. Gỗ người chơi đặt không bị chặt. Tối đa 256 khối. Giảm độ bền từng khối. Trồng lại cây con và làm lá rụng nhanh nếu bật.
- Đào cả mạch: quặng cùng loại trong hộp bán kính 4, tối đa 64 khối. Cần cuốc. Mỗi khối được roll nhân đôi riêng.
- Enchant dễ: mỗi lựa chọn trên bàn enchant chỉ tốn 5 cấp kinh nghiệm (PrepareItemEnchantEvent đặt chi phí). Số kệ sách và cấp enchant vẫn do vanilla quyết định.
- Toggle theo người chơi và global. Hiệu lực = global AND quyền AND toggle của người chơi. Lưu SQLite plugins/SpeedSMP/data.db, nạp khi vào server.
- Claim: với chặt cây và đào mạch, plugin phát BlockBreakEvent cho từng khối trước khi phá. Bị hủy thì bỏ qua khối đó. Quyền speedsmp.bypass.protection bỏ qua bước này.
- PlaceholderAPI: %speedsmp_<feature>% trả về on hoặc off, chỉ nạp khi PlaceholderAPI đang chạy.

## Edge cases
- Quit/restart: toggle còn nguyên nếu toggles.persist = true.
- Công cụ gãy giữa chừng chặt cây hoặc đào mạch: dừng, không phá thêm.
- Vượt max-blocks: dừng và báo giới hạn.
- Toggle global tắt một tính năng: người chơi không dùng được dù toggle cá nhân bật (nhưng vẫn lưu toggle).
- Hai người cùng dùng: xử lý độc lập, không có trạng thái chung trừ cache toggle.
- Lò nung và giá pha thuốc không có người chơi: dùng giá trị mặc định toggles.default-enabled.
- Không có quyền: GUI hiện barrier, lệnh báo "không có quyền".
- Chạy từ console: các lệnh cần người chơi báo "chỉ dành cho người chơi".
- Shift-click và kéo item không lấy icon khỏi GUI (MenuListener).

## Acceptance (from the user's spec; none run on a server yet)
- Nung 1 item khoảng 1 giây cho furnace, smoker, blast furnace.
- Pha thuốc khoảng 0,5 giây.
- Đào quặng không Fortune: 25% nhân đôi drop.
- Đào quặng Fortune 3: 55% nhân đôi drop.
- Silk Touch: không nhân đôi.
- Chặt cây tự nhiên và cây trồng; không chặt nhà gỗ.
- Gỗ người chơi đặt không bị chặt.
- Veinminer đào quặng trong bán kính 4, tối đa 64 khối.
- Enchant với 5 kệ sách và 5 cấp XP cho enchant cấp 30. Chưa đạt được chính xác: Bukkit API không cho đặt cấp enchant; xem README.
- Enchant với 3 kệ sách: max level 18. Chưa đạt được, cùng lý do.
- Toggle người chơi hoạt động và lưu sau restart.
- Global toggle tắt một tính năng: người chơi không dùng được.
- Claim protection: khối trong vùng bảo vệ không bị chặt/đào.
- Shift-click và kéo item không lấy icon khỏi GUI.
