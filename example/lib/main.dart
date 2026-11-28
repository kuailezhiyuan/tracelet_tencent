import 'package:flutter/material.dart';
import 'package:tracelet/tracelet.dart' as tl;
import 'package:tracelet_tencent/tracelet_tencent.dart';

void main() => runApp(const TencentExampleApp());

class TencentExampleApp extends StatelessWidget {
  const TencentExampleApp({super.key});

  @override
  Widget build(BuildContext context) => MaterialApp(
    title: 'Tracelet Tencent',
    theme: ThemeData(colorSchemeSeed: Colors.blue),
    home: const LocationExample(),
  );
}

class LocationExample extends StatefulWidget {
  const LocationExample({super.key});

  @override
  State<LocationExample> createState() => _LocationExampleState();
}

class _LocationExampleState extends State<LocationExample> {
  final _key = TextEditingController();
  bool _busy = false;
  bool _ready = false;
  String _status = 'Enter your Android key before requesting location.';

  @override
  void dispose() {
    _key.dispose();
    super.dispose();
  }

  Future<void> _locate() async {
    setState(() => _busy = true);
    try {
      await TraceletTencent.configure(androidApiKey: _key.text);
      await tl.Tracelet.ready(
        const tl.Config(
          android: tl.AndroidConfig(
            foregroundService: tl.ForegroundServiceConfig(enabled: false),
          ),
          app: tl.AppConfig(stopOnTerminate: true, startOnBoot: false),
        ),
      );
      _ready = true;
      await tl.Tracelet.requestLocationAuthorization();
      final position = await tl.Tracelet.getCurrentPosition();
      if (mounted) setState(() => _status = position.toMap().toString());
    } catch (error, stack) {
      debugPrint('Example foreground acquisition failed: $error');
      debugPrintStack(stackTrace: stack);
      if (mounted) setState(() => _status = error.toString());
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  @override
  Widget build(BuildContext context) => Scaffold(
    appBar: AppBar(title: const Text('Tracelet Tencent')),
    body: ListView(
      padding: const EdgeInsets.all(20),
      children: [
        TextField(
          controller: _key,
          enabled: !_busy && !_ready,
          decoration: const InputDecoration(
            labelText: 'Tencent Android API key',
          ),
          onChanged: (_) => setState(() {}),
        ),
        FilledButton(
          onPressed: !_busy && _key.text.trim().isNotEmpty ? _locate : null,
          child: Text(_busy ? 'Locating...' : 'Get current location'),
        ),
        const SizedBox(height: 20),
        SelectableText(_status),
      ],
    ),
  );
}
