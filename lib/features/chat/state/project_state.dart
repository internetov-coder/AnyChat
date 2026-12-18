import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../app_providers.dart';
import '../../../core/storage/db.dart';
import '../../settings/app_settings.dart';

final chatProjectsProvider = StreamProvider<List<ChatProjectRow>>(
  (ref) => ref.watch(projectRepositoryProvider).watchProjects(),
);

final projectDocumentsProvider = StreamProvider.autoDispose
    .family<List<ProjectDocumentRow>, int>(
      (ref, id) => ref.watch(projectRepositoryProvider).watchDocuments(id),
    );

final projectReferenceProvider = StreamProvider.autoDispose.family<String, int>(
  (ref, id) => ref.watch(projectRepositoryProvider).watchReferenceText(id),
);

final draftProjectProvider = NotifierProvider<ProjectSelection, int?>(
  ProjectSelection.new,
);

final historyProjectProvider = NotifierProvider<ProjectSelection, int?>(
  ProjectSelection.new,
);

class ProjectSelection extends Notifier<int?> {
  @override
  int? build() => null;

  void select(int? id) => state = id;
}

AppSettings settingsForProject(AppSettings settings, ChatProjectRow? project) {
  final model = project?.modelId;
  final provider = project?.providerId;
  if (model == null ||
      provider == null ||
      (settings.selectedModelId == model &&
          settings.selectedProviderId == provider)) {
    return settings;
  }
  return settings.copyWith(
    selectedModelId: model,
    selectedProviderId: provider,
    modelContextWindow: null,
    modelModalities: const {},
    modelReasoningEfforts: const [],
    modelReasoningSupported: null,
    modelToolCallsSupported: null,
    reasoningEffort: '',
  );
}
