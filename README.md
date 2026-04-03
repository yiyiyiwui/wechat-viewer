## 要求
Python 3.10+
微信 4.x

## 安装环境依赖
pip install -r requirements.txt
pip install pycryptodome

# 解密数据库到decrypted文件下
python main.py decrypt

# 进去prod文件夹的WechatClone类中中启动main方法

# py目录下 启动
python main.py

# 网页查看实时消息
http://localhost:5678/

# 解密成功
all_keys.json

# 层级
---------------------------------------------------------------------------------------------------------
WeChat Decrypted Database
├── bizchat/                  ← 企业群/企业聊天
│   └── bizchat.db            ← 群聊记录（企业群）
│
├── contact/                  ← 联系人信息
│   ├── contact.db            ← 联系人数据（个人+群）
│   └── contact_fts.db        ← 搜索索引
│
├── emoticon/                 ← 表情包
│   └── emoticon.db           ← 表情信息
│
├── favorite/                 ← 收藏
│   ├── favorite.db           ← 收藏内容
│   └── favorite_fts.db       ← 搜索索引
│
├── general/                  ← 微信基础信息
│   └── general.db            ← 设置和基础配置
│
├── hardlink/                 ← 文件管理
│   └── hardlink.db           ← 本地硬链接映射
│
├── head_image/               ← 用户头像
│   └── head_image.db         ← 头像数据
│
├── message/                  ← 聊天记录
│   ├── message_0.db          ← 个人+群聊天记录
│   ├── biz_message_0.db      ← 企业群消息
│   ├── media_0.db            ← 附件、图片、语音
│   ├── message_fts.db        ← 聊天记录搜索索引
│   └── message_resource.db   ← 多媒体资源
│
├── session/                  ← 会话信息
│   ├── session.db            ← 会话列表（个人+群）
│   ├── session.db-shm        ← 内存缓存
│   └── session.db-wal        ← 日志文件
│
├── sns/                      ← 微信朋友圈
│   └── sns.db                ← 朋友圈内容
│
├── solitaire/                ← 微信小游戏“接龙”
│   └── solitaire.db          ← 游戏数据
│
├── _monitor_cache/           ← 缓存数据
│   ├── message_message_0.db  ← 缓存的聊天记录
│   └── message_message_resource.db ← 缓存的多媒体资源
│
└── wechat_db_viewer.py       ← 浏览/解析数据库的脚本
---------------------------------------------------------------------------------------------------------

