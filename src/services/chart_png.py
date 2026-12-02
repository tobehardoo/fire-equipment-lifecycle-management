"""从持久化的结构化图表数据渲染 PNG。"""

from __future__ import annotations

from io import BytesIO
from pathlib import Path
from threading import Lock
from typing import Annotated, Literal

from pydantic import BaseModel, ConfigDict, Field, ValidationError


ChartType = Literal["bar", "column", "line", "pie"]
Label = Annotated[str, Field(max_length=160)]
ChartValue = Annotated[float, Field(allow_inf_nan=False, ge=-1e12, le=1e12)]
_COLORS = ("#176755", "#2969ad", "#ba5936", "#7449a3", "#77712a", "#9d3c68")
_FONT_FILES = (
    Path("C:/Windows/Fonts/msyh.ttc"),
    Path("/usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc"),
    Path("/System/Library/Fonts/PingFang.ttc"),
)
_RENDER_LOCK = Lock()


class ChartPoint(BaseModel):
    model_config = ConfigDict(extra="forbid", frozen=True)

    label: Label
    value: ChartValue
    series: Label = ""


class ChartExportSpec(BaseModel):
    model_config = ConfigDict(extra="forbid", frozen=True)

    kind: ChartType
    points: tuple[ChartPoint, ...] = Field(min_length=1, max_length=200)
    title: Label = ""
    axis_x_title: Label = ""
    axis_y_title: Label = ""
    horizontal: bool = False
    stacked: bool = False


def chart_export_spec(chart_type: str, config: dict[str, object]) -> ChartExportSpec | None:
    """仅保存导出所需的文本、数值和图表类型，不保留来自 MCP 的 HTML 或选项脚本。"""
    if chart_type not in {"bar", "column", "line", "pie"}:
        return None
    inner = config.get("input")
    chart = inner if isinstance(inner, dict) else config
    rows = chart.get("data")
    if not isinstance(rows, list) or not 1 <= len(rows) <= 200:
        return None
    label_key = "time" if chart_type == "line" else "category"
    points = []
    for row in rows:
        if not isinstance(row, dict):
            return None
        value = row.get("value")
        if isinstance(value, bool) or not isinstance(value, (float, int)):
            return None
        points.append({
            "label": row.get(label_key),
            "value": value,
            "series": row.get("group") or "",
        })
    try:
        return ChartExportSpec.model_validate({
            "kind": chart_type,
            "points": points,
            "title": chart.get("title") or "",
            "axis_x_title": chart.get("axisXTitle") or "",
            "axis_y_title": chart.get("axisYTitle") or "",
            "horizontal": chart_type == "bar" and chart.get("orientation") != "vertical",
            "stacked": chart_type in {"bar", "column"} and (
                not chart.get("group") and chart.get("stack", True) is True
            ),
        })
    except ValidationError:
        return None


def render_chart_png(spec: ChartExportSpec) -> bytes:
    """以 Agg 按需绘制静态 PNG，不执行图表 HTML 或访问图表服务。"""
    # Matplotlib 在 API 进程内延迟加载，且其字体缓存不支持并发绘制。
    from matplotlib.backends.backend_agg import FigureCanvasAgg
    from matplotlib.figure import Figure
    from matplotlib.font_manager import FontProperties
    from matplotlib.text import Text
    from matplotlib.ticker import MaxNLocator

    labels = list(dict.fromkeys(point.label for point in spec.points))
    series = list(dict.fromkeys(point.series for point in spec.points))
    positions = {label: index for index, label in enumerate(labels)}
    values = [point.value for point in spec.points]
    with _RENDER_LOCK:
        height = max(5, min(20, 3.7 + len(labels) * 0.34)) if spec.horizontal else 5
        figure = Figure(figsize=(9.2, height), dpi=160, layout="constrained")
        canvas = FigureCanvasAgg(figure)
        axis = figure.add_subplot()
        if spec.title:
            axis.set_title(spec.title, loc="left", pad=16, fontweight="bold", fontsize=15)
        if spec.kind == "pie":
            if all(value >= 0 for value in values) and any(values):
                axis.pie(values, labels=[point.label for point in spec.points], colors=_COLORS,
                         autopct="%1.0f%%", wedgeprops={"edgecolor": "white"})
            else:
                axis.set_axis_off()
                axis.text(0.5, 0.5, "无可绘制数据", transform=axis.transAxes, ha="center", va="center")
        else:
            axis.set_xlabel(spec.axis_x_title)
            axis.set_ylabel(spec.axis_y_title)
            axis.spines[["top", "right"]].set_visible(False)
            axis.set_axisbelow(True)
            value_axis = axis.xaxis if spec.horizontal else axis.yaxis
            value_axis.set_major_locator(MaxNLocator(integer=all(value.is_integer() for value in values)))
            axis.grid(axis="x" if spec.horizontal else "y", color="#dfebea")
            if spec.horizontal:
                axis.set_yticks(range(len(labels)), labels=labels)
                axis.invert_yaxis()
            else:
                rotate = 35 if len(labels) > 7 or any(len(label) > 8 for label in labels) else 0
                axis.set_xticks(range(len(labels)), labels=labels, rotation=rotate,
                               ha="right" if rotate else "center")
            lower = [0.0] * len(labels)
            upper = [0.0] * len(labels)
            width = 0.72 if spec.stacked or spec.kind == "line" else 0.72 / len(series)
            for index, name in enumerate(series):
                points = [point for point in spec.points if point.series == name]
                x = [positions[point.label] for point in points]
                y = [point.value for point in points]
                style = {"color": _COLORS[index % len(_COLORS)], "label": name or "_nolegend_"}
                if spec.kind == "line":
                    axis.plot(x, y, marker="o", linewidth=2, **style)
                    continue
                baseline = []
                if spec.stacked:
                    for position, value in zip(x, y, strict=True):
                        totals = upper if value >= 0 else lower
                        baseline.append(totals[position])
                        totals[position] += value
                else:
                    x = [position + (index - (len(series) - 1) / 2) * width for position in x]
                if spec.horizontal:
                    axis.barh(x, y, height=width, left=baseline or None, **style)
                else:
                    axis.bar(x, y, width=width, bottom=baseline or None, **style)
            if any(series):
                axis.legend(frameon=False)

        font_path = next((path for path in _FONT_FILES if path.is_file()), None)
        for label in figure.findobj(Text):
            label.set_parse_math(False)
            label.set_usetex(False)
            if font_path is not None:
                label.set_fontproperties(FontProperties(
                    fname=font_path, size=label.get_fontsize(), weight=label.get_fontweight(),
                ))
        with BytesIO() as stream:
            canvas.print_png(stream)
            return stream.getvalue()
