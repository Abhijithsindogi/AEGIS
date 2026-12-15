import unittest
from package import cell, permissions


class AccessTest(unittest.TestCase):
    def test_private(self):
        self.assertEqual(permissions({"highway": "residential", "access": "private"}), 0)

    def test_foot_exception(self):
        self.assertEqual(permissions({"highway": "residential", "access": "private", "foot": "yes"}), 3)

    def test_oneway(self):
        self.assertEqual(permissions({"highway": "primary", "oneway": "-1"}), 11)

    def test_conditional(self):
        self.assertEqual(permissions({"highway": "primary", "access:conditional": "no @ wet"}), 0)

    def test_walk_only(self):
        self.assertEqual(permissions({"highway": "steps"}), 3)

    def test_grid(self):
        self.assertEqual(cell(12.87, 74.85), (643, 3742))
