#!/usr/bin/env python3
"""仅改写未签名发行 JAR 的 raw/config 账号，使用 Python 3 标准库。"""

import argparse
import io
from pathlib import Path
import re
import zipfile


CONFIG_PATH = "raw/config"
MAX_ACCOUNT = 9223372036854775807


def parse_account(value):
    """全程使用整数校验，避免大于 2^53 的账号经浮点转换失真。"""
    if not re.fullmatch(r"[0-9]{1,19}", value):
        raise argparse.ArgumentTypeError("account-id 必须是十进制正整数")
    account = int(value)
    if not 1 <= account <= MAX_ACCOUNT:
        raise argparse.ArgumentTypeError("account-id 必须在 1～9223372036854775807 之间")
    return account


def rewrite_jar(source, destination, account):
    """完整校验后生成新包；原包不改，非配置条目的解压字节及元信息保留。"""
    if not isinstance(account, int) or isinstance(account, bool) or not 1 <= account <= MAX_ACCOUNT:
        raise ValueError("账号超出 Java long 正整数范围")
    if source.resolve() == destination.resolve() or destination.exists():
        raise ValueError("输出文件已存在或与输入相同，请指定新的输出路径")
    with zipfile.ZipFile(source) as jar:
        entries = jar.infolist()
        names = [entry.filename for entry in entries]
        if len(names) != len(set(names)):
            raise ValueError("JAR 包含重复 ZIP 条目，拒绝修改")
        for name in names:
            upper = name.upper()
            if upper.startswith("META-INF/") and (
                    upper.endswith((".SF", ".RSA", ".DSA", ".EC"))
                    or upper.startswith("META-INF/SIG-")):
                raise ValueError("不支持已签名 JAR，请使用未签名发行模板")
        if CONFIG_PATH not in names:
            raise ValueError("JAR 缺少 raw/config，请使用支持账号配置的新版模板")
        try:
            config = jar.read(CONFIG_PATH).decode("utf-8")
        except UnicodeDecodeError as error:
            raise ValueError("raw/config 必须使用 UTF-8 单行账号配置") from error
        active = [line.strip() for line in config.splitlines()
                  if line.strip() and not line.lstrip().startswith(("#", "!"))]
        pattern = r"(?m)^[ \t]*Account_id[ \t]*=[ \t]*([0-9]{0,19})[ \t]*\r?$"
        matches = list(re.finditer(pattern, config))
        if len(active) != 1 or len(matches) != 1:
            raise ValueError("raw/config 必须仅有一行 Account_id=空或正整数，可附加注释")
        previous = matches[0].group(1)
        old = parse_account(previous) if previous else None
        replacement = (config[:matches[0].start(1)] + str(account)
                       + config[matches[0].end(1):]).encode("utf-8")
        # 读取全部条目验证 CRC 后才创建输出，损坏输入不会留下发行半成品。
        buffer = io.BytesIO()
        with zipfile.ZipFile(buffer, "w") as result:
            result.comment = jar.comment
            for entry in entries:
                data = replacement if entry.filename == CONFIG_PATH else jar.read(entry)
                result.writestr(entry, data)
    # xb 同时拒绝检查后才出现的目标文件，不覆盖原包或已有客户包。
    with destination.open("xb") as output:
        output.write(buffer.getvalue())
    return old


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--jar", required=True, type=Path, help="未签名的原始客户端 JAR")
    parser.add_argument("--account-id", required=True, type=parse_account, help="客户账号 ID")
    parser.add_argument("--output", required=True, type=Path, help="尚不存在的新 JAR 路径")
    args = parser.parse_args()
    try:
        old = rewrite_jar(args.jar, args.output, args.account_id)
    except (OSError, ValueError, argparse.ArgumentTypeError, RuntimeError, zipfile.BadZipFile) as error:
        parser.exit(1, "修改失败：%s\n" % error)
    print("已生成 %s\n原账号：%s\n新账号：%s" % (
        args.output, "未配置" if old is None else old, args.account_id))


if __name__ == "__main__":
    main()
