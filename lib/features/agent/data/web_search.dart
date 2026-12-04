import 'package:dio/dio.dart';

import '../../../core/network/dio_client.dart';
import '../domain/agent_models.dart';

class WebSearch {
  const WebSearch([this._dio]);

  final Dio? _dio;

  Future<List<SearchHit>> search(
    String query,
    String apiKey, {
    CancelToken? cancelToken,
  }) async {
    final response = await (_dio ?? DioClient.instance).get<Object?>(
      'https://api.search.brave.com/res/v1/web/search',
      queryParameters: {'q': query, 'count': 5, 'safesearch': 'strict'},
      options: Options(
        headers: {'X-Subscription-Token': apiKey, 'Accept': 'application/json'},
        followRedirects: false,
        receiveTimeout: const Duration(seconds: 20),
      ),
      cancelToken: cancelToken,
    );
    final data = response.data;
    if (data is! Map) throw const FormatException('Invalid search response');
    final web = data['web'];
    final results = web is Map ? web['results'] : null;
    if (results == null) return const [];
    if (results is! List) throw const FormatException('Invalid search results');
    return _hits(results, snippet: 'description');
  }

  Future<List<SearchHit>> exa(
    String query,
    String apiKey, {
    CancelToken? cancelToken,
  }) async {
    final response = await (_dio ?? DioClient.instance).post<Object?>(
      'https://api.exa.ai/search',
      data: {'query': query, 'numResults': 5},
      options: Options(
        headers: {'x-api-key': apiKey, 'Accept': 'application/json'},
        followRedirects: false,
        receiveTimeout: const Duration(seconds: 20),
      ),
      cancelToken: cancelToken,
    );
    if (response.data case {'results': final List results}) {
      return _hits(results, snippet: 'summary');
    }
    throw const FormatException('Invalid Exa response');
  }

  List<SearchHit> _hits(List results, {required String snippet}) => [
    for (final row in results.take(5).whereType<Map>())
      ?SearchHit.parse({
        'title': row['title'],
        'url': row['url'],
        'snippet': row[snippet],
      }),
  ];
}
