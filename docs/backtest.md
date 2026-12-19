# 称重达标记录预测的滚动回测

[结果与校准曲线](backtest.html) · [分方向和分箱明细](backtest-results.txt)

使用 JDK 17 或 21 和 Python 3.9 以上版本，下载以下文件到仓库外。按参数顺序传入各文件实际路径。下载文件的 SHA-256 须匹配脚本中的快照。

1. [DASL Fitness](https://dasl.datadescription.com/download/data/3964)，保存为 fitness.txt
2. [Figshare 英文版称重 CSV](https://ndownloader.figshare.com/files/34438829)，保存为 weight.csv
3. [VITALISE 体重 JSON](https://zenodo.org/api/records/10777370/files/weight-2023-04-21-2023-10-20-37e23d5a-1901-4ce3-bcac-f4ea36bc0b1d.json/content)，保存为 vitalise.json
4. [Krone 等，PLOS ONE，S1 数据](https://journals.plos.org/plosone/article/file?type=supplementary&id=info:doi/10.1371/journal.pone.0232680.s001)，保存为 plos.csv

```text
python tools/backtest.py fitness.txt weight.csv vitalise.json plos.csv
```

四份数据只供本地回测。Java 运行器按人独立运行，序列初始不足或未来观察期未满均不评分。目标相对当日体重增减 1.5%，所以同一序列无需转换重量单位。日期内重复称重取平均值。每行分数按数据源、期限、方向、场景数、模型 Brier、基线 Brier 输出。bin 行依次列出数据源、期限、从 0 开始的分箱编号、场景数、平均预测值和发生率。

DASL 和 Figshare 用于选择模型。初版仅以近七日均重为参照，直接平移过去的轨迹，Figshare 的 56 天 Brier 为 0.37500，高于基线 0.33182。最终版以最近体重和七日均重的平均数为参照，并将历史路径与其镜像等权合并。固定方案后才使用 PLOS 数据。PLOS 7 天和 14 天分别为 0.12538 和 0.20322，优于基线 0.13774 和 0.24679。PLOS 记录不足以验证 56 天。VITALISE 没有可评分窗口。窗口重叠、观察人数有限，不能推断普遍有效或已校准。
