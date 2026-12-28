# RandomTP: đặc tả

## Lệnh
| Lệnh | Quyền | Lỗi/ghi chú |
|---|---|---|
| `/rtp` | randomtp.use | Mở GUI nếu bật, không thì RTP thế giới hiện tại. Người chơi only. |
| `/rtp gui` | randomtp.use | Mở GUI, hoặc RTP thế giới hiện tại nếu GUI tắt. |
| `/rtp <world>` | randomtp.use + randomtp.world.<world> | Thế giới không tồn tại / bị tắt / không có quyền: báo lỗi. |
| `/rtp back` | randomtp.back | Dùng một lần trong back.ttl-seconds. Hết hạn: báo. Có back.cooldown-seconds (bỏ qua với randomtp.back.nocooldown). |
| `/rtp cancel` | randomtp.use | Hủy tìm kiếm hoặc warmup. Không có gì chạy: báo. |
| `/rtp other <player> [world]` | randomtp.admin | Không có người chơi: báo. Theo force-rtp.yml. Console dùng được. |
| `/rtp reload` | randomtp.admin | Đọc lại config, messages, dò lại vùng bảo vệ. Không reload DB. |
| `/rtp info [player]` | randomtp.admin | Console không có player thì báo thiếu người chơi. |
| `/rtp stats` | randomtp.admin | Thống kê phiên. |

## Tính năng
- Tìm vị trí an toàn bất đồng bộ (chunk), kiểm tra trên luồng chính. Thế giới phải có khối trong config.
- Warmup đếm ngược bằng action bar; hủy khi di chuyển, nhận sát thương (trừ VOID/FALL), đổi thế giới, thoát, hoặc lệnh cancel.
- Hồi chiêu thành công theo người chơi, có tier randomtp.cooldown.<n> (thấp nhất thắng) và randomtp.bypass.cooldown.
- Tìm vị trí thất bại: chờ cooldown.fail-seconds trước khi thử lại (chống spam sinh chunk).
- Bất tử ngắn sau khi RTP đến nơi (teleport.invulnerability-seconds).
- Quay lại vị trí trước RTP (/rtp back), lưu trong SQLite, còn sau restart trong TTL.
- GUI chọn thế giới, có nút quay lại và nút đóng; thế giới không có quyền thì ẩn, tắt thì hiện ô không khả dụng.
- PlaceholderAPI: cooldown, can_use, last_world.
- Vùng bảo vệ WorldGuard/GriefPrevention: bỏ qua nếu có, dò bằng reflection.
- Không có tính năng tiền.

## Trường hợp biên
- Thoát khi đang tìm vị trí: phiên bị hủy, kết quả tìm được bị bỏ.
- Thoát khi đang teleport: teleport hoàn tất hoặc thất bại, không có tác dụng phụ về tiền.
- Hai lệnh /rtp liên tiếp: lần sau báo "đang chạy".
- Đổi thế giới khi warmup: hủy.
- Thế giới min-radius < 0 hoặc min >= max: tắt khi tải, có cảnh báo.
- Cấu hình reload đổi giữa chừng: phiên đang chạy giữ thế giới cũ.
- Restart: cooldown và back còn nguyên; hồi chiêu thất bại thì reset.
