# 公开 Demo 签名

`huoyan-receipt-demo.jks` 是本项目生成的公开演示密钥，不能用作商业发布签名。

- alias：`huoyan-receipt-demo`
- storePassword / keyPassword：`huoyan-demo`
- RSA 2048，有效期 3650 天；Debug 和默认 Release 都使用此密钥，便于本地升级测试。

正式发布在不提交的 local.properties 中完整配置四项签名参数。不要提交正式私钥、真实密码或绝对私有路径。
