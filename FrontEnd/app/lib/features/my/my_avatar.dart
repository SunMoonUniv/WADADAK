import 'package:flutter/widgets.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'my_screen.dart' show myProfileProvider;

/// 내 프로필 사진. 아직 못 받았거나 사진이 없으면 null이고, [WdAvatar]가 기본 아바타를 그린다.
final myAvatarProvider = Provider<ImageProvider?>((ref) {
  final url = ref.watch(myProfileProvider).value?.profileImageUrl;
  return url == null ? null : NetworkImage(url);
});
