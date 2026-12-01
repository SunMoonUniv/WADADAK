import 'package:flutter/material.dart';
import 'package:wadadak_design_system/wadadak_design_system.dart';

/// 아직 코스(또는 대결할 기록)를 고르기 전 썸네일. 지도 바탕에 점선 경로와 출발점,
/// 가운데 라임 [+] 표시로 "여기서 고른다"는 걸 보여 준다. [WdRouteThumbnail] 안에 넣는다.
class PickPlaceholder extends StatelessWidget {
  const PickPlaceholder({super.key});

  @override
  Widget build(BuildContext context) => Semantics(
    label: '선택 전',
    child: CustomPaint(
      painter: _PickPainter(),
      child: const SizedBox.expand(),
    ),
  );
}

class _PickPainter extends CustomPainter {
  @override
  void paint(Canvas canvas, Size size) {
    final w = size.width, h = size.height;
    // 길(흰 선) 두 줄로 지도처럼 보이게 한다.
    final street = Paint()
      ..color = WdColors.white
      ..strokeWidth = 4
      ..strokeCap = StrokeCap.round;
    canvas.drawLine(Offset(0, h * .30), Offset(w, h * .18), street);
    canvas.drawLine(Offset(w * .28, h), Offset(w * .40, 0), street);

    // 점선 경로
    final route = Path()
      ..moveTo(w * .14, h * .80)
      ..cubicTo(w * .30, h * .55, w * .45, h * .95, w * .62, h * .62)
      ..cubicTo(w * .74, h * .40, w * .80, h * .30, w * .88, h * .22);
    final dash = Paint()
      ..color = WdColors.ghost
      ..style = PaintingStyle.stroke
      ..strokeWidth = 2.5
      ..strokeCap = StrokeCap.round;
    for (final metric in route.computeMetrics()) {
      for (var d = 0.0; d < metric.length; d += 9) {
        canvas.drawPath(metric.extractPath(d, d + 5), dash);
      }
    }
    // 출발점
    canvas.drawCircle(Offset(w * .14, h * .80), 4, Paint()..color = WdColors.green);
    canvas.drawCircle(Offset(w * .14, h * .80), 2, Paint()..color = WdColors.white);

    // 가운데 라임 [+]
    final c = Offset(w / 2, h / 2);
    canvas.drawCircle(c, 14, Paint()..color = WdColors.lime);
    final plus = Paint()
      ..color = WdColors.ink
      ..strokeWidth = 2.4
      ..strokeCap = StrokeCap.round;
    canvas.drawLine(c.translate(-6, 0), c.translate(6, 0), plus);
    canvas.drawLine(c.translate(0, -6), c.translate(0, 6), plus);
  }

  @override
  bool shouldRepaint(covariant CustomPainter oldDelegate) => false;
}
