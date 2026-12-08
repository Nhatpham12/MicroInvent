-- Review PR #17: khóa theo người dùng khi tạo job xuất, để giới hạn số job đang chạy / người đúng cả khi
-- gửi nhiều request cùng lúc (đếm + thêm job trong 1 transaction giữ khóa dòng của người đó).
CREATE TABLE export_user_locks (
  user_id INT PRIMARY KEY
);
