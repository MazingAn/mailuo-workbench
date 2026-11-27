import importlib.util
from pathlib import Path
import unittest
import cv2
import numpy as np

spec = importlib.util.spec_from_file_location("worker", Path(__file__).parents[2] / "main/resources/contracts/recognize_scan.py")
worker = importlib.util.module_from_spec(spec)
spec.loader.exec_module(worker)

class GeometryTests(unittest.TestCase):
    def test_crop_origin_and_normalized_frame(self):
        image = np.full((800, 600, 3), 255, np.uint8)
        image[200:500, 100:400] = 0
        cropped, x, y = worker.trim_white_margin(image)
        rows = [("合同金额人民币128万元", .98, [[[10, 20], [100, 20], [100, 40], [10, 40]]])]
        restored = worker.restore_coordinates(rows, cropped.shape[1], cropped.shape[0], x, y, None)
        result = worker.page_result(1, restored, 600, 800)
        point = result["regions"][0]["polygons"][0][0]
        self.assertAlmostEqual(point[0], (x + 10) / 600)
        self.assertAlmostEqual(point[1], (y + 20) / 800)
        self.assertEqual(result["lines"], ["合同金额人民币128万元"])

    def test_rotated_ocr_is_restored_to_original_raster(self):
        rows = [("验收日期", .97, [[[10, 20], [30, 20], [30, 40], [10, 40]]])]
        clockwise = worker.restore_coordinates(rows, 200, 300, 50, 60, cv2.ROTATE_90_CLOCKWISE)
        self.assertEqual(clockwise[0][2][0][0], [70.,349.])
        counter = worker.restore_coordinates(rows, 200, 300, 50, 60, cv2.ROTATE_90_COUNTERCLOCKWISE)
        self.assertEqual(counter[0][2][0][0], [229.,70.])

    def test_merging_text_preserves_each_detected_polygon(self):
        class Result:
            txts = ["合同金额", "128万元"]
            scores = [.99, .96]
            boxes = np.array([[[10,10],[60,10],[60,30],[10,30]],[[65,10],[120,10],[120,30],[65,30]]])
        rows = worker.read_lines(lambda *args, **kwargs: Result(), np.zeros((200,200,3),np.uint8))
        self.assertEqual(len(rows),1)
        self.assertEqual(rows[0][0],"合同金额128万元")
        self.assertEqual(len(rows[0][2]),2)
        self.assertEqual(rows[0][1],.96)

if __name__ == "__main__": unittest.main()
