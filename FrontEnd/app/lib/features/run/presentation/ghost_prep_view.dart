import 'package:flutter/material.dart';
import 'package:go_router/go_router.dart';
import 'package:wadadak_design_system/wadadak_design_system.dart';

import '../../../routes.dart';
import '../application/course_run_entry.dart';
import '../domain/course_run.dart';
import '../domain/own_ghost.dart';
import '../domain/free_ghost.dart';
import '../domain/run_models.dart';
import 'course_prep_view.dart';
import 'free_ghost_record_choice.dart';
import 'my_record_card.dart';
import 'pick_placeholder.dart';

class GhostRunPrep extends StatelessWidget {
  const GhostRunPrep({
    super.key,
    required this.course,
    required this.ghost,
    required this.kind,
    this.locked = false,
    this.freeGhost,
  });
  final CourseSelection? course;
  final PreparedCourseGhost? ghost;
  final GhostRecordKind kind;
  final bool locked;
  final PreparedFreeGhost? freeGhost;

  @override
  Widget build(BuildContext context) {
    if (kind == GhostRecordKind.personal) {
      final free = freeGhost;
      final choose = locked
          ? null
          : () => context.push(Routes.runFreeGhostSelect);
      return Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          GestureDetector(
            onTap: choose,
            child: WdSelectedCourseCard(
              title: free == null
                  ? '내 자유 기록 선택'
                  : freeGhostRecordTitle(free.startedAt),
              meta: free == null
                  ? '저장된 자유러닝 기록에서 선택'
                  : '${(free.originalDistanceM / 1000).toStringAsFixed(2)} km · ${freeGhostRecordDate(free.startedAt)}',
              status: free == null ? '1km 이상 · 경로 확인 후 사용' : '자유러닝 · 경로 재생 가능',
              changeLabel: '기록 선택',
              onChange: choose,
              thumbnail: free == null
                  ? const PickPlaceholder()
                  : FreeGhostRouteThumbnail(
                      segments: free.reference.routeSegments,
                    ),
            ),
          ),
          const SizedBox(height: 8),
          // 위 카드에 [기록 선택]이 있어 여기는 비교 시간만 보인다. 눌러도 같은 기록 선택으로 간다.
          MyRecordCard(
            name: free == null ? '대결할 기록을 골라 주세요' : '지난 기록의 나',
            meta: free == null ? '내 자유 기록 선택 ›' : '대결 비교 시간 · 정지 포함',
            value: free == null
                ? '—'
                : formatRunTime(Duration(seconds: free.replay.seconds)),
            onTap: choose,
          ),
          const SizedBox(height: 8),
          const WdInfoBanner('선택한 기록의 경로를 따라 고스트와 대결해요.', plain: true),
        ],
      );
    }
    final selected = ghost;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        IgnorePointer(
          ignoring: locked,
          child: CourseRunPrep(course: course, ghost: true),
        ),
        const SizedBox(height: 8),
        // 대결 상대 카드(Figma A2). 누르면 내 완주 기록 고르기(C2)로 간다.
        MyRecordCard(
          mine: selected?.publicPeriod == null,
          name: selected == null
                ? '내 완주 기록 선택'
                : selected.publicPeriod == null
                ? '대결 상대 · 내 완주 기록'
                : '대결 상대 · 공개 코스 기록',
            meta: course == null
                ? '코스를 먼저 골라 주세요'
                : selected == null
                ? '내 최고·최근·과거 완주 기록 · 기록 선택 ›'
                : selected.publicPeriod == null
                ? '정지 포함 · 다른 내 기록 선택 ›'
                : '정지 포함 · 내 완주 기록으로 변경 ›',
          value: selected == null
              ? '—'
              : formatRunTime(Duration(seconds: selected.seconds)),
          onTap: course == null || locked
              ? null
              : () => context.push(Routes.runOwnGhostSelect),
        ),
        const SizedBox(height: 8),
        const WdInfoBanner('고스트와의 거리 차이를 실시간으로 확인하세요.', plain: true),
      ],
    );
  }
}
